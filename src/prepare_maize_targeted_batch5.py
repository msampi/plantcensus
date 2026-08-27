#!/usr/bin/env python3
"""Prepare a small, duplicate-safe training batch from training-only videos."""

import hashlib
import json
from pathlib import Path

import cv2
import numpy as np


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "dataset" / "field_sources" / "crop_rows" / "maize"
OUTPUT = ROOT / "dataset" / "maize_field_labeling"
MANIFEST = OUTPUT / "manifest.json"
SESSIONS = ("20161108", "20161202", "20161216")
BATCH = "b05_targeted_training"
TARGET_IMAGES = 20
MIN_TIME_GAP_MS = 2200


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def metrics(frame):
    small = cv2.resize(frame, (320, 180), interpolation=cv2.INTER_AREA)
    blue, green, red = cv2.split(small.astype(np.float32))
    vegetation = (green > red * 1.035) & (green > blue * 1.025) & (green > 42)
    green_ratio = float(vegetation.mean())
    gray = cv2.cvtColor(small.astype(np.uint8), cv2.COLOR_BGR2GRAY)
    brightness = float(gray.mean())
    sharpness = float(cv2.Laplacian(gray, cv2.CV_64F).var())
    # Prefer useful but manageable scenes: visible vegetation, adequate focus,
    # and no extreme exposure. Dense scenes remain eligible but are not allowed
    # to dominate the batch.
    useful_green = min(green_ratio, 0.20) / 0.20
    focus = min(sharpness, 650.0) / 650.0
    exposure = 1.0 - min(abs(brightness - 125.0) / 125.0, 1.0)
    score = 0.50 * useful_green + 0.35 * focus + 0.15 * exposure
    return score, green_ratio, brightness, sharpness


def main():
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if BATCH in manifest.get("batches", {}):
        print(json.dumps({"batch": BATCH, "added": 0, "reason": "already_exists"}, indent=2))
        return

    used = {}
    known_hashes = {item.get("sha256") for item in manifest["images"] if item.get("sha256")}
    for item in manifest["images"]:
        used.setdefault(item.get("source"), []).append(int(item.get("timestampMs", -1000000)))

    per_source = {}
    for session in SESSIONS:
        for video in sorted((SOURCE / f"session_{session}" / "original_videos").glob("*")):
            source_name = video.relative_to(ROOT).as_posix()
            capture = cv2.VideoCapture(str(video))
            fps = float(capture.get(cv2.CAP_PROP_FPS))
            total = int(capture.get(cv2.CAP_PROP_FRAME_COUNT))
            if fps <= 0 or total <= 0:
                capture.release()
                continue
            candidates = []
            for fraction in np.linspace(0.04, 0.96, 47):
                index = round((total - 1) * float(fraction))
                timestamp_ms = round(index * 1000 / fps)
                if any(abs(timestamp_ms - old) < MIN_TIME_GAP_MS for old in used.get(source_name, [])):
                    continue
                capture.set(cv2.CAP_PROP_POS_FRAMES, index)
                ok, frame = capture.read()
                if not ok:
                    continue
                score, green_ratio, brightness, sharpness = metrics(frame)
                if green_ratio < 0.002 or sharpness < 35:
                    continue
                candidates.append((score, session, source_name, video.stem, index,
                                   timestamp_ms, green_ratio, brightness, sharpness, frame.copy()))
            capture.release()
            candidates.sort(reverse=True, key=lambda item: item[0])
            chosen = []
            for item in candidates:
                if all(abs(item[5] - other[5]) >= MIN_TIME_GAP_MS for other in chosen):
                    chosen.append(item)
                if len(chosen) == 2:
                    break
            if chosen:
                per_source[source_name] = chosen

    # One image per video first maximizes scene diversity; only then use a
    # second frame from the strongest sources.
    first = sorted((items[0] for items in per_source.values()), reverse=True, key=lambda item: item[0])
    second = sorted((items[1] for items in per_source.values() if len(items) > 1),
                    reverse=True, key=lambda item: item[0])
    selected = (first + second)[:TARGET_IMAGES]

    additions = []
    for sequence, item in enumerate(selected, start=1):
        score, session, source_name, stem, index, timestamp_ms, green_ratio, brightness, sharpness, frame = item
        name = f"{session}_{stem}_{BATCH}_{sequence:02d}_t{timestamp_ms:07d}ms.jpg"
        relative = f"images/train/{name}"
        destination = OUTPUT / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        if not cv2.imwrite(str(destination), frame, [cv2.IMWRITE_JPEG_QUALITY, 94]):
            raise RuntimeError(f"No se pudo guardar {destination}")
        digest = sha256(destination)
        if digest in known_hashes:
            destination.unlink(missing_ok=True)
            continue
        known_hashes.add(digest)
        additions.append({
            "image": relative, "split": "train", "session": session,
            "source": source_name, "sourceType": "video_frame", "batch": BATCH,
            "trainingEligible": True, "frameIndex": index, "timestampMs": timestamp_ms,
            "greenRatio": round(green_ratio, 4), "brightness": round(brightness, 2),
            "sharpness": round(sharpness, 2), "selectionScore": round(score, 4), "sha256": digest,
        })

    manifest["images"].extend(additions)
    manifest["counts"] = {split: sum(item["split"] == split for item in manifest["images"])
                          for split in ("train", "validation", "test")}
    manifest.setdefault("batches", {})[BATCH] = {
        "images": len(additions),
        "purpose": "Diversidad controlada de escenas de entrenamiento para corregir omisiones sin contaminar prueba.",
        "trainingEligible": True,
        "duplicatePolicy": "SHA-256 plus 2.2-second minimum separation from existing frames",
    }
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"batch": BATCH, "added": len(additions), "counts": manifest["counts"]}, indent=2))


if __name__ == "__main__":
    main()
