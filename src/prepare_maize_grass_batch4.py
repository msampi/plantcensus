#!/usr/bin/env python3
"""Select hard, grass-rich frames from training sessions for active learning."""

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
BATCH = "b04_grass_training"
TARGET_IMAGES = 15
MIN_TIME_GAP_MS = 900


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def vegetation_score(frame):
    small = cv2.resize(frame, (320, 180), interpolation=cv2.INTER_AREA)
    blue, green, red = cv2.split(small.astype(np.float32))
    mask = (green > red * 1.04) & (green > blue * 1.03) & (green > 45)
    green_ratio = float(mask.mean())
    gray = cv2.cvtColor(small.astype(np.uint8), cv2.COLOR_BGR2GRAY)
    sharpness = float(cv2.Laplacian(gray, cv2.CV_64F).var())
    brightness = float(gray.mean())
    edges = cv2.Canny(gray, 50, 130) > 0
    green_edges = float((edges & mask).mean())
    exposure_penalty = max(0.0, 55.0 - brightness) / 80 + max(0.0, brightness - 210.0) / 80
    score = 7.0 * green_ratio + 5.0 * green_edges + min(sharpness, 900.0) / 900.0 - exposure_penalty
    return score, green_ratio, green_edges, brightness, sharpness


def main():
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if BATCH in manifest.get("batches", {}):
        print(json.dumps({"batch": BATCH, "added": 0, "reason": "already_exists"}, indent=2))
        return

    used = {}
    known_hashes = set()
    for item in manifest["images"]:
        used.setdefault(item.get("source"), []).append(int(item.get("timestampMs", -1000000)))
        if item.get("sha256"):
            known_hashes.add(item["sha256"])

    candidates = []
    for session in SESSIONS:
        video_dir = SOURCE / f"session_{session}" / "original_videos"
        for video in sorted(video_dir.glob("*")):
            source_name = video.relative_to(ROOT).as_posix()
            capture = cv2.VideoCapture(str(video))
            fps = float(capture.get(cv2.CAP_PROP_FPS))
            total = int(capture.get(cv2.CAP_PROP_FRAME_COUNT))
            if fps <= 0 or total <= 0:
                capture.release()
                continue
            per_video = []
            for fraction in np.linspace(0.06, 0.94, 31):
                index = round((total - 1) * float(fraction))
                timestamp_ms = round(index * 1000 / fps)
                if any(abs(timestamp_ms - previous) < MIN_TIME_GAP_MS for previous in used.get(source_name, [])):
                    continue
                capture.set(cv2.CAP_PROP_POS_FRAMES, index)
                ok, frame = capture.read()
                if not ok:
                    continue
                metrics = vegetation_score(frame)
                per_video.append((*metrics, session, source_name, video.stem, index, timestamp_ms, frame.copy()))
            capture.release()
            if per_video:
                candidates.append(max(per_video, key=lambda item: item[0]))

    selected = sorted(candidates, key=lambda item: item[0], reverse=True)[:TARGET_IMAGES]
    additions = []
    for sequence, item in enumerate(selected, start=1):
        score, green_ratio, green_edges, brightness, sharpness, session, source_name, stem, index, timestamp_ms, frame = item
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
        additions.append(
            {
                "image": relative,
                "split": "train",
                "session": session,
                "source": source_name,
                "sourceType": "video_frame",
                "batch": BATCH,
                "hardCase": "grass_rich",
                "frameIndex": index,
                "timestampMs": timestamp_ms,
                "brightness": round(brightness, 2),
                "sharpness": round(sharpness, 2),
                "greenRatio": round(green_ratio, 4),
                "greenEdgeRatio": round(green_edges, 4),
                "selectionScore": round(score, 4),
                "sha256": digest,
            }
        )

    manifest["images"].extend(additions)
    manifest["counts"] = {
        split: sum(item["split"] == split for item in manifest["images"])
        for split in ("train", "validation", "test")
    }
    manifest.setdefault("batches", {})[BATCH] = {
        "images": len(additions),
        "purpose": "Casos difíciles con vegetación abundante para mejorar recall sin contaminar el holdout.",
        "trainingEligible": True,
    }
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"batch": BATCH, "added": len(additions), "counts": manifest["counts"]}, indent=2))


if __name__ == "__main__":
    main()
