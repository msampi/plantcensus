#!/usr/bin/env python3
"""Add a second, non-overlapping labeling batch from the original maize videos."""

import hashlib
import json
from pathlib import Path

import cv2


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "dataset" / "field_sources" / "crop_rows" / "maize"
OUTPUT = ROOT / "dataset" / "maize_field_labeling"
MANIFEST = OUTPUT / "manifest.json"
SESSION_SPLITS = {
    "20161108": "train",
    "20161202": "train",
    "20161216": "train",
    "20161228": "validation",
    "20170304": "test",
}
# Deliberately offset from batch 1: 8, 29, 50, 71 and 92 percent.
FRACTIONS = (0.20, 0.80)
BATCH = "b02"


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def quality(frame):
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    brightness = float(gray.mean())
    sharpness = float(cv2.Laplacian(gray, cv2.CV_64F).var())
    exposure_penalty = max(0.0, 45.0 - brightness) * 12.0 + max(0.0, brightness - 220.0) * 12.0
    return sharpness - exposure_penalty, brightness, sharpness


def best_frame(capture, target, fps, total):
    radius = max(1, round(fps * 0.7))
    step = max(1, round(fps * 0.2))
    candidates = []
    for index in range(max(0, target - radius), min(total, target + radius + 1), step):
        capture.set(cv2.CAP_PROP_POS_FRAMES, index)
        ok, frame = capture.read()
        if ok:
            score, brightness, sharpness = quality(frame)
            candidates.append((score, index, brightness, sharpness, frame))
    if not candidates:
        raise RuntimeError(f"No se pudo leer un fotograma cercano a {target}")
    return max(candidates, key=lambda item: item[0])


def main():
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    known_images = {item["image"] for item in manifest["images"]}
    additions = []

    for session, split in SESSION_SPLITS.items():
        video_dir = SOURCE / f"session_{session}" / "original_videos"
        for video in sorted(video_dir.glob("*")):
            capture = cv2.VideoCapture(str(video))
            fps = float(capture.get(cv2.CAP_PROP_FPS))
            total = int(capture.get(cv2.CAP_PROP_FRAME_COUNT))
            if fps <= 0 or total <= 0:
                capture.release()
                continue
            for sequence, fraction in enumerate(FRACTIONS, start=1):
                target = round((total - 1) * fraction)
                _, index, brightness, sharpness, frame = best_frame(capture, target, fps, total)
                timestamp_ms = round(index * 1000 / fps)
                name = f"{session}_{video.stem}_{BATCH}_{sequence}_t{timestamp_ms:07d}ms.jpg"
                relative = f"images/{split}/{name}"
                if relative in known_images:
                    continue
                destination = OUTPUT / relative
                destination.parent.mkdir(parents=True, exist_ok=True)
                if not cv2.imwrite(str(destination), frame, [cv2.IMWRITE_JPEG_QUALITY, 92]):
                    raise RuntimeError(f"No se pudo guardar {destination}")
                additions.append(
                    {
                        "image": relative,
                        "split": split,
                        "session": session,
                        "source": video.relative_to(ROOT).as_posix(),
                        "sourceType": "video_frame",
                        "batch": BATCH,
                        "frameIndex": index,
                        "timestampMs": timestamp_ms,
                        "brightness": round(brightness, 2),
                        "sharpness": round(sharpness, 2),
                        "sha256": sha256(destination),
                    }
                )
                known_images.add(relative)
            capture.release()

    manifest["images"].extend(additions)
    manifest["counts"] = {
        split: sum(item["split"] == split for item in manifest["images"])
        for split in ("train", "validation", "test")
    }
    manifest.setdefault("batches", {})[BATCH] = {
        "fractions": list(FRACTIONS),
        "images": len(additions),
        "purpose": "Nuevos fotogramas para corrección humana y segundo ciclo de aprendizaje activo.",
    }
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"batch": BATCH, "added": len(additions), "counts": manifest["counts"]}, indent=2))


if __name__ == "__main__":
    main()
