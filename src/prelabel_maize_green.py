#!/usr/bin/env python3
"""Create conservative maize box suggestions from vegetation color and shape."""

import argparse
import json
import sqlite3
import uuid
from pathlib import Path

import cv2
import numpy as np


ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "dataset" / "maize_field_labeling"
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MEDIA = ROOT / "label-studio-data" / "media"
OUTPUT = DATASET / "prelabels.json"
PREVIEWS = DATASET / "prelabel_previews"
PROJECT_ID = 3


def task_rows():
    connection = sqlite3.connect(DB)
    connection.row_factory = sqlite3.Row
    rows = connection.execute(
        """
        select t.id, t.data, t.file_upload_id,
               exists(select 1 from task_completion a
                      where a.task_id=t.id and a.was_cancelled=0) as annotated,
               f.file
        from task t
        left join data_import_fileupload f on f.id=t.file_upload_id
        where t.project_id=?
        order by t.id
        """,
        (PROJECT_ID,),
    ).fetchall()
    connection.close()
    return rows


def vegetation_boxes(image, conservative=False, sensitive=False):
    height, width = image.shape[:2]
    hsv = cv2.cvtColor(image, cv2.COLOR_BGR2HSV)
    blue, green, red = cv2.split(image.astype(np.int16))
    hue, saturation, value = cv2.split(hsv)

    excess_green = 2 * green - red - blue
    if sensitive:
        mask = (
            (excess_green > 18)
            & (green > red + 3)
            & (green > blue + 3)
            & (hue >= 18)
            & (hue <= 92)
            & (saturation >= 35)
            & (value >= 30)
        ).astype(np.uint8) * 255
    else:
        mask = (
            (excess_green > 44)
            & (green > red + 12)
            & (green > blue + 8)
            & (hue >= 31)
            & (hue <= 88)
            & (saturation >= 62)
            & (value >= 35)
        ).astype(np.uint8) * 255

    scale = max(width, height) / 1920.0
    opening = 1 if sensitive else max(3, round(3 * scale) | 1)
    joining = max(3, round((6 if sensitive else 9) * scale) | 1)
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (opening, opening)))
    joined = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (joining, joining)))
    joined = cv2.dilate(joined, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (joining, joining)), iterations=1)

    count, labels, stats, _ = cv2.connectedComponentsWithStats(joined)
    boxes = []
    for component in range(1, count):
        component_mask = labels == component
        green_pixels = int(np.count_nonzero(mask[component_mask]))
        ys, xs = np.where(component_mask & (mask > 0))
        if not len(xs):
            continue
        x1, x2 = int(xs.min()), int(xs.max()) + 1
        y1, y2 = int(ys.min()), int(ys.max()) + 1
        if sensitive:
            minimum_green = max(10, round(width * height * 0.000008))
        else:
            minimum_green = max(28, round(width * height * (0.000025 + 0.000035 * ((y1 + y2) / 2 / height))))
        if green_pixels < minimum_green:
            continue
        box_width, box_height = x2 - x1, y2 - y1
        if box_width < 4 or box_height < 4:
            continue
        # In clear row scenes, isolated slivers are usually detached leaves,
        # clothing or compression noise rather than complete plants.
        touches_frame = x1 <= 2 or y1 <= 2 or x2 >= width - 2 or y2 >= height - 2
        if conservative and box_width < width * 0.025 and not touches_frame:
            continue
        if box_width * box_height > width * height * 0.12:
            continue
        fill = green_pixels / max(1, box_width * box_height)
        if fill < (0.010 if sensitive else 0.018):
            continue
        padding = max(4, round(max(box_width, box_height) * 0.10))
        x1, y1 = max(0, x1 - padding), max(0, y1 - padding)
        x2, y2 = min(width, x2 + padding), min(height, y2 + padding)
        score = min(0.88, 0.48 + 0.22 * min(1.0, fill / 0.12) + 0.18 * min(1.0, green_pixels / 900.0))
        boxes.append((x1, y1, x2, y2, score))
    return boxes, mask


def label_studio_results(boxes, width, height):
    results = []
    for x1, y1, x2, y2, score in boxes:
        results.append(
            {
                "id": uuid.uuid4().hex[:10],
                "from_name": "label",
                "to_name": "image",
                "type": "rectanglelabels",
                "score": round(score, 4),
                "original_width": width,
                "original_height": height,
                "image_rotation": 0,
                "value": {
                    "x": x1 * 100 / width,
                    "y": y1 * 100 / height,
                    "width": (x2 - x1) * 100 / width,
                    "height": (y2 - y1) * 100 / height,
                    "rotation": 0,
                    "rectanglelabels": ["maize_seedling"],
                },
            }
        )
    return results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--previews", action="store_true")
    parser.add_argument("--task-id", type=int, action="append")
    parser.add_argument("--first-task", type=int)
    parser.add_argument("--last-task", type=int)
    parser.add_argument("--conservative", action="store_true")
    parser.add_argument("--sensitive", action="store_true")
    parser.add_argument("--output", type=Path, default=OUTPUT)
    parser.add_argument("--model-version", default="green_proposal_v1")
    args = parser.parse_args()

    predictions = []
    preview_ids = {203, 209, 219, 244, 289, 314, 335}
    if args.previews:
        PREVIEWS.mkdir(parents=True, exist_ok=True)

    for row in task_rows():
        if args.task_id is not None and row["id"] not in args.task_id:
            continue
        if args.first_task is not None and row["id"] < args.first_task:
            continue
        if args.last_task is not None and row["id"] > args.last_task:
            continue
        if row["annotated"] or not row["file"]:
            continue
        source = MEDIA / row["file"]
        image = cv2.imread(str(source))
        if image is None:
            raise RuntimeError(f"No se pudo leer {source}")
        boxes, _ = vegetation_boxes(image, conservative=args.conservative, sensitive=args.sensitive)
        height, width = image.shape[:2]
        results = label_studio_results(boxes, width, height)
        predictions.append({"task": row["id"], "score": 0.55, "model_version": args.model_version, "result": results})

        if args.previews and row["id"] in preview_ids:
            preview = image.copy()
            for x1, y1, x2, y2, score in boxes:
                cv2.rectangle(preview, (x1, y1), (x2, y2), (55, 220, 45), max(2, width // 900))
                cv2.putText(preview, f"{score:.2f}", (x1, max(16, y1 - 4)), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (55, 220, 45), 1, cv2.LINE_AA)
            cv2.imwrite(str(PREVIEWS / f"task_{row['id']}.jpg"), preview, [cv2.IMWRITE_JPEG_QUALITY, 88])

    args.output.write_text(json.dumps(predictions, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"tasks": len(predictions), "boxes": sum(len(item["result"]) for item in predictions), "output": str(args.output)}, indent=2))


if __name__ == "__main__":
    main()
