#!/usr/bin/env python3
"""Generate field box proposals from the existing permissively licensed maize segmenter."""

import argparse
import json
import sqlite3
import uuid
from pathlib import Path

import cv2
import numpy as np
import torch
import torch.nn.functional as F
from torchvision.models.segmentation import lraspp_mobilenet_v3_large


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MEDIA = ROOT / "label-studio-data" / "media"
CHECKPOINT = ROOT / "models" / "maize_lraspp" / "best.pt"
OUTPUT = ROOT / "dataset" / "maize_field_labeling" / "model_prelabels.json"
PREVIEWS = ROOT / "dataset" / "maize_field_labeling" / "model_prelabel_previews"
PROJECT_ID = 3


def rows():
    connection = sqlite3.connect(DB)
    connection.row_factory = sqlite3.Row
    result = connection.execute(
        """
        select t.id, f.file,
               exists(select 1 from task_completion a where a.task_id=t.id and a.was_cancelled=0) annotated
        from task t join data_import_fileupload f on f.id=t.file_upload_id
        where t.project_id=? order by t.id
        """,
        (PROJECT_ID,),
    ).fetchall()
    connection.close()
    return result


def make_model(device):
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=3)
    checkpoint = torch.load(CHECKPOINT, map_location=device, weights_only=False)
    model.load_state_dict(checkpoint["model"])
    return model.to(device).eval()


@torch.inference_mode()
def boxes_for(model, image, device, size=640):
    height, width = image.shape[:2]
    rgb = cv2.cvtColor(image, cv2.COLOR_BGR2RGB)
    hsv = cv2.cvtColor(image, cv2.COLOR_BGR2HSV)
    blue, green, red = cv2.split(image.astype(np.int16))
    excess_green = 2 * green - red - blue
    vegetation = (
        (excess_green > 38)
        & (hsv[:, :, 0] >= 30)
        & (hsv[:, :, 0] <= 90)
        & (hsv[:, :, 1] >= 52)
    )
    tensor = torch.from_numpy(rgb).permute(2, 0, 1).float().div_(255).unsqueeze(0)
    tensor = F.interpolate(tensor, (size, size), mode="bilinear", align_corners=False).to(device)
    probabilities = model(tensor)["out"].softmax(1)[0, 1]
    probability = F.interpolate(probabilities[None, None], (height, width), mode="bilinear", align_corners=False)[0, 0].cpu().numpy()
    mask = (probability >= 0.42).astype(np.uint8) * 255
    kernel_size = max(5, round(max(width, height) / 220) | 1)
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (kernel_size, kernel_size))
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3)))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, kernel)
    count, labels, stats, _ = cv2.connectedComponentsWithStats(mask)
    boxes = []
    for component in range(1, count):
        x, y, box_width, box_height, area = stats[component]
        if area < width * height * 0.00002 or area > width * height * 0.12:
            continue
        component_probability = probability[labels == component]
        confidence = float(component_probability.mean())
        if confidence < 0.48:
            continue
        vegetation_pixels = int(np.count_nonzero(vegetation[labels == component]))
        if vegetation_pixels < max(20, round(area * 0.045)):
            continue
        padding = max(4, round(max(box_width, box_height) * 0.08))
        x1, y1 = max(0, x - padding), max(0, y - padding)
        x2, y2 = min(width, x + box_width + padding), min(height, y + box_height + padding)
        boxes.append((x1, y1, x2, y2, min(0.92, confidence)))
    return boxes


def results(boxes, width, height):
    return [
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
        for x1, y1, x2, y2, score in boxes
    ]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--previews-only", action="store_true")
    parser.add_argument("--device", choices=("cpu", "cuda", "auto"), default="auto")
    args = parser.parse_args()
    device = torch.device("cuda" if args.device == "cuda" or (args.device == "auto" and torch.cuda.is_available()) else "cpu")
    model = make_model(device)
    preview_ids = {203, 209, 219, 244, 289, 314, 335}
    PREVIEWS.mkdir(parents=True, exist_ok=True)
    predictions = []
    for row in rows():
        if row["annotated"]:
            continue
        if args.previews_only and row["id"] not in preview_ids:
            continue
        image = cv2.imread(str(MEDIA / row["file"]))
        boxes = boxes_for(model, image, device)
        height, width = image.shape[:2]
        predictions.append({"task": row["id"], "score": 0.60, "model_version": "maize_lraspp_field_proposal_v1", "result": results(boxes, width, height)})
        if row["id"] in preview_ids:
            preview = image.copy()
            for x1, y1, x2, y2, score in boxes:
                cv2.rectangle(preview, (x1, y1), (x2, y2), (55, 220, 45), max(2, width // 900))
            cv2.imwrite(str(PREVIEWS / f"task_{row['id']}.jpg"), preview, [cv2.IMWRITE_JPEG_QUALITY, 88])
    OUTPUT.write_text(json.dumps(predictions, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"device": str(device), "tasks": len(predictions), "boxes": sum(len(item["result"]) for item in predictions)}, indent=2))


if __name__ == "__main__":
    main()
