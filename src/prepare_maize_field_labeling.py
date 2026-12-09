#!/usr/bin/env python3
"""Extract a traceable, session-split maize labeling set from clean field videos."""

import hashlib
import json
import math
import shutil
from pathlib import Path

import cv2


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "dataset" / "field_sources" / "crop_rows" / "maize"
OUTPUT = ROOT / "dataset" / "maize_field_labeling"
SESSION_SPLITS = {
    "20161108": "train",
    "20161202": "train",
    "20161216": "train",
    "20161228": "validation",
    "20170304": "test",
}
FRAMES_PER_VIDEO = 5


def file_sha256(path):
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


def best_frame_near(capture, target, fps, total_frames):
    radius = max(1, round(fps * 0.8))
    step = max(1, round(fps * 0.2))
    candidates = []
    for index in range(max(0, target - radius), min(total_frames, target + radius + 1), step):
        capture.set(cv2.CAP_PROP_POS_FRAMES, index)
        ok, frame = capture.read()
        if ok:
            score, brightness, sharpness = quality(frame)
            candidates.append((score, index, brightness, sharpness, frame))
    if not candidates:
        raise RuntimeError(f"No se pudo leer un fotograma cercano a {target}")
    return max(candidates, key=lambda item: item[0])


def extract_video(video, session, split):
    capture = cv2.VideoCapture(str(video))
    fps = float(capture.get(cv2.CAP_PROP_FPS))
    total_frames = int(capture.get(cv2.CAP_PROP_FRAME_COUNT))
    if fps <= 0 or total_frames <= 0:
        raise RuntimeError(f"Video inválido: {video}")

    records = []
    for sequence in range(FRAMES_PER_VIDEO):
        fraction = 0.08 + (0.84 * sequence / max(1, FRAMES_PER_VIDEO - 1))
        target = round((total_frames - 1) * fraction)
        _, frame_index, brightness, sharpness, frame = best_frame_near(capture, target, fps, total_frames)
        timestamp_ms = round(frame_index * 1000 / fps)
        name = f"{session}_{video.stem}_t{timestamp_ms:07d}ms.jpg"
        destination = OUTPUT / "images" / split / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        if not cv2.imwrite(str(destination), frame, [cv2.IMWRITE_JPEG_QUALITY, 92]):
            raise RuntimeError(f"No se pudo guardar {destination}")
        records.append(
            {
                "image": destination.relative_to(OUTPUT).as_posix(),
                "split": split,
                "session": session,
                "source": video.relative_to(ROOT).as_posix(),
                "sourceType": "video_frame",
                "frameIndex": frame_index,
                "timestampMs": timestamp_ms,
                "brightness": round(brightness, 2),
                "sharpness": round(sharpness, 2),
                "sha256": file_sha256(destination),
            }
        )
    capture.release()
    return records


def copy_references(session_dir, session, split):
    records = []
    reference_dir = session_dir / "reference_images"
    if not reference_dir.exists():
        return records
    for source in sorted(reference_dir.glob("*")):
        if source.suffix.lower() not in {".jpg", ".jpeg", ".png"}:
            continue
        destination = OUTPUT / "images" / split / f"{session}_{source.name}"
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)
        image = cv2.imread(str(destination))
        _, brightness, sharpness = quality(image)
        records.append(
            {
                "image": destination.relative_to(OUTPUT).as_posix(),
                "split": split,
                "session": session,
                "source": source.relative_to(ROOT).as_posix(),
                "sourceType": "original_photo",
                "brightness": round(brightness, 2),
                "sharpness": round(sharpness, 2),
                "sha256": file_sha256(destination),
            }
        )
    return records


def main():
    records = []
    for session, split in SESSION_SPLITS.items():
        session_dir = SOURCE / f"session_{session}"
        videos = sorted((session_dir / "original_videos").glob("*"))
        for video in videos:
            records.extend(extract_video(video, session, split))
        records.extend(copy_references(session_dir, session, split))

    counts = {
        split: sum(record["split"] == split for record in records)
        for split in ("train", "validation", "test")
    }
    manifest = {
        "schema": "plantcensus.maize_labeling.v1",
        "crop": "crop.maize",
        "classPolicy": {
            "maize_seedling": "Una caja ajustada por planta de maíz; incluir hojas y tallo visibles, sin suelo ni sombra.",
            "uncertain_cluster": "Usar solo cuando no sea posible separar visualmente plantas solapadas.",
            "negativeImage": "Completar sin cajas cuando no haya plantas de maíz visibles.",
        },
        "splitPolicy": "Sesiones completas; nunca fotogramas del mismo video en divisiones distintas.",
        "sessionSplits": SESSION_SPLITS,
        "framesPerVideo": FRAMES_PER_VIDEO,
        "counts": counts,
        "images": records,
    }
    OUTPUT.mkdir(parents=True, exist_ok=True)
    (OUTPUT / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"total": len(records), **counts}, indent=2))


if __name__ == "__main__":
    main()
