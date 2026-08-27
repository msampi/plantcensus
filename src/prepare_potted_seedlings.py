#!/usr/bin/env python3
"""Create reviewable weak box annotations for the potted-seedling lab dataset.

The heuristic looks for dark pot regions that contain green vegetation. Its
output is deliberately marked as weak labels and must be visually reviewed
before training. It never modifies the original camera files.
"""

import json
import shutil
from pathlib import Path

import cv2
import numpy as np


ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "dataset" / "raw"
OUTPUT = ROOT / "dataset" / "potted_seedlings"


def intersection_over_union(a, b):
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[2], b[2]), min(a[3], b[3])
    intersection = max(0, x2 - x1) * max(0, y2 - y1)
    area_a = max(0, a[2] - a[0]) * max(0, a[3] - a[1])
    area_b = max(0, b[2] - b[0]) * max(0, b[3] - b[1])
    return intersection / max(area_a + area_b - intersection, 1)


def detect_boxes(image):
    height, width = image.shape[:2]
    scale = min(1.0, 1200.0 / max(width, height))
    small = cv2.resize(image, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    sh, sw = small.shape[:2]
    hsv = cv2.cvtColor(small, cv2.COLOR_BGR2HSV)
    gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)

    green = cv2.inRange(hsv, (25, 38, 25), (100, 255, 255))
    green = cv2.morphologyEx(green, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    green = cv2.dilate(green, np.ones((7, 7), np.uint8), iterations=1)

    floor_level = float(np.median(gray))
    dark_limit = int(max(48, min(118, floor_level * 0.62)))
    dark = cv2.threshold(gray, dark_limit, 255, cv2.THRESH_BINARY_INV)[1]
    dark = cv2.morphologyEx(dark, cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8))
    contours, _ = cv2.findContours(dark, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    image_area = sw * sh
    candidates = []
    for contour in contours:
        x, y, bw, bh = cv2.boundingRect(contour)
        area = cv2.contourArea(contour)
        if area < image_area * 0.00012 or area > image_area * 0.12:
            continue
        aspect = bw / max(bh, 1)
        fill_ratio = area / max(bw * bh, 1)
        if aspect < 0.38 or aspect > 1.9 or fill_ratio < 0.28:
            continue
        pad_x = int(bw * 0.16)
        pad_top = int(bh * 0.42)
        pad_bottom = int(bh * 0.08)
        x1, y1 = max(0, x - pad_x), max(0, y - pad_top)
        x2, y2 = min(sw, x + bw + pad_x), min(sh, y + bh + pad_bottom)
        plant_y2 = min(sh, y + int(bh * 0.72))
        green_pixels = cv2.countNonZero(green[y1:plant_y2, x1:x2])
        if green_pixels < max(16, (x2 - x1) * max(1, plant_y2 - y1) * 0.0025):
            continue
        candidates.append([x1, y1, x2, y2, green_pixels])

    candidates.sort(key=lambda item: item[4], reverse=True)
    kept = []
    for candidate in candidates:
        box = candidate[:4]
        if all(intersection_over_union(box, previous) < 0.45 for previous in kept):
            kept.append(box)

    inverse = 1.0 / scale
    return [[round(value * inverse) for value in box] for box in kept]


def main():
    files = sorted(RAW.glob("IMG_20260824_*.jpg"))
    if not files:
        raise SystemExit("No se encontraron fotos IMG_20260824_*.jpg")
    if OUTPUT.exists():
        shutil.rmtree(OUTPUT)
    images_dir = OUTPUT / "images"
    labels_dir = OUTPUT / "labels"
    previews_dir = OUTPUT / "previews"
    images_dir.mkdir(parents=True)
    labels_dir.mkdir()
    previews_dir.mkdir()

    records = []
    total_boxes = 0
    for path in files:
        image = cv2.imread(str(path))
        if image is None:
            continue
        height, width = image.shape[:2]
        boxes = detect_boxes(image)
        total_boxes += len(boxes)
        shutil.copy2(path, images_dir / path.name)
        lines = []
        for x1, y1, x2, y2 in boxes:
            cx, cy = (x1 + x2) / 2 / width, (y1 + y2) / 2 / height
            bw, bh = (x2 - x1) / width, (y2 - y1) / height
            lines.append(f"0 {cx:.6f} {cy:.6f} {bw:.6f} {bh:.6f}")
        (labels_dir / f"{path.stem}.txt").write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")

        preview = image.copy()
        for index, (x1, y1, x2, y2) in enumerate(boxes, 1):
            cv2.rectangle(preview, (x1, y1), (x2, y2), (40, 220, 70), max(4, width // 700))
            cv2.putText(preview, str(index), (x1, max(25, y1 - 8)), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (40, 220, 70), 2)
        max_side = 900
        preview_scale = min(1.0, max_side / max(width, height))
        preview = cv2.resize(preview, None, fx=preview_scale, fy=preview_scale, interpolation=cv2.INTER_AREA)
        cv2.imwrite(str(previews_dir / path.name), preview, [cv2.IMWRITE_JPEG_QUALITY, 88])
        records.append({"image": path.name, "width": width, "height": height, "boxes": boxes, "box_count": len(boxes)})

    metadata = {
        "task": "object_detection",
        "class": "potted_seedling",
        "source_pattern": "IMG_20260824_*.jpg",
        "annotation_method": "automatic dark-pot plus green-vegetation heuristic",
        "annotation_status": "weak_labels_require_human_review",
        "images": len(records),
        "boxes": total_boxes,
        "records": records,
    }
    (OUTPUT / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"images": len(records), "boxes": total_boxes, "output": str(OUTPUT)}))


if __name__ == "__main__":
    main()
