#!/usr/bin/env python3
"""Create compact Label Studio proposals from maize-center heatmap peaks."""

import argparse
import json
import sqlite3
import uuid
from pathlib import Path

import torch
from PIL import Image
from torchvision.models.segmentation import lraspp_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor

from train_maize_center_heatmap import peaks


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MEDIA = ROOT / "label-studio-data" / "media" / "upload" / "3"
DEFAULT_CHECKPOINT = ROOT / "models" / "maize_center_heatmap_v1" / "best.pt"
DEFAULT_OUTPUT = ROOT / "dataset" / "maize_field_labeling" / "model_prelabels.json"


def infer_region(model, image, size, device, threshold, left=0, top=0):
    """Return detections in original-image pixel coordinates for one crop."""
    crop_width, crop_height = image.size
    resized = image.resize((size, size), Image.Resampling.BILINEAR)
    tensor = pil_to_tensor(resized).float().unsqueeze(0).to(device) / 255.0
    logits = model(tensor)["out"]
    detected = peaks(logits, threshold)[0]
    return [
        (
            left + x * (crop_width - 1) / (size - 1),
            top + y * (crop_height - 1) / (size - 1),
            score,
        )
        for x, y, score in detected
    ]


def tiled_detections(model, image, size, device, threshold, overlap, merge_radius):
    """Infer on overlapping square views and merge repeated plant centers."""
    width, height = image.size
    side = min(width, height)
    stride = max(1, int(side * (1.0 - overlap)))

    if width >= height:
        positions = list(range(0, max(1, width - side + 1), stride))
        positions.append(width - side)
        boxes = [(position, 0, position + side, side) for position in sorted(set(positions))]
    else:
        positions = list(range(0, max(1, height - side + 1), stride))
        positions.append(height - side)
        boxes = [(0, position, side, position + side) for position in sorted(set(positions))]

    candidates = []
    for left, top, right, bottom in boxes:
        crop = image.crop((left, top, right, bottom))
        candidates.extend(infer_region(model, crop, size, device, threshold, left, top))

    radius_pixels = merge_radius * min(width, height)
    kept = []
    for candidate in sorted(candidates, key=lambda item: item[2], reverse=True):
        x, y, _ = candidate
        if all((x - kx) ** 2 + (y - ky) ** 2 > radius_pixels ** 2 for kx, ky, _ in kept):
            kept.append(candidate)
    return kept


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--task-id", type=int, action="append")
    parser.add_argument("--first-task", type=int)
    parser.add_argument("--last-task", type=int)
    parser.add_argument("--threshold", type=float, default=0.15)
    parser.add_argument("--box-width", type=float, default=4.0, help="Width as percent of the original image")
    parser.add_argument("--box-height", type=float, default=6.0, help="Height as percent of the original image")
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--tiled", action="store_true", help="Use overlapping square crops for large/portrait images")
    parser.add_argument("--tile-overlap", type=float, default=0.35)
    parser.add_argument("--merge-radius", type=float, default=0.025, help="Duplicate-center radius relative to shortest side")
    parser.add_argument("--checkpoint", type=Path, default=DEFAULT_CHECKPOINT)
    parser.add_argument("--model-version", default="maize_center_heatmap_v1")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()

    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    size = int(checkpoint.get("size", 384))
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=1)
    model.load_state_dict(checkpoint["model"]); model.to(device).eval()

    connection = sqlite3.connect(DB)
    rows = connection.execute(
        """
        select t.id, t.data
        from task t
        where t.project_id=3
          and not exists (
              select 1 from task_completion a
              where a.task_id=t.id and a.was_cancelled=0
          )
        order by t.id
        """
    ).fetchall()
    connection.close()

    payload = []
    with torch.no_grad():
        for task_id, data_json in rows:
            if args.task_id is not None and task_id not in args.task_id:
                continue
            if args.first_task is not None and task_id < args.first_task:
                continue
            if args.last_task is not None and task_id > args.last_task:
                continue
            data = json.loads(data_json)
            source = MEDIA / data["image"].rsplit("/", 1)[-1]
            image = Image.open(source).convert("RGB")
            width, height = image.size
            if args.tiled:
                detected = tiled_detections(
                    model, image, size, device, args.threshold,
                    args.tile_overlap, args.merge_radius,
                )
            else:
                detected = infer_region(model, image, size, device, args.threshold)
            results = []
            for x, y, score in detected:
                cx, cy = x * 100 / max(1, width - 1), y * 100 / max(1, height - 1)
                results.append(
                    {
                        "id": uuid.uuid4().hex[:10],
                        "from_name": "plant_center", "to_name": "image", "type": "keypointlabels",
                        "score": round(score, 5), "original_width": width, "original_height": height,
                        "image_rotation": 0,
                        "value": {
                            "x": cx, "y": cy, "width": 0.8,
                            "keypointlabels": ["maize_center"],
                        },
                    }
                )
            payload.append({"task": task_id, "score": args.threshold, "model_version": args.model_version, "result": results})
            print(json.dumps({"task": task_id, "centers": len(results)}), flush=True)

    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"tasks": len(payload), "centers": sum(len(item["result"]) for item in payload)}))


if __name__ == "__main__":
    main()
