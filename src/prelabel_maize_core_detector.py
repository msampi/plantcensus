#!/usr/bin/env python3
"""Generate editable Label Studio predictions from the trained maize-core detector."""

import argparse
import json
import sqlite3
import uuid
from pathlib import Path

import torch
import numpy as np
from PIL import Image
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MEDIA = ROOT / "label-studio-data" / "media" / "upload" / "3"
DEFAULT_OUTPUT = ROOT / "dataset" / "maize_field_labeling" / "model_prelabels.json"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--first-task", type=int, default=294)
    parser.add_argument("--last-task", type=int, default=346)
    parser.add_argument("--threshold", type=float, default=0.25)
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--checkpoint", default=str(ROOT / "models" / "maize_core_ssdlite" / "best.pt"))
    parser.add_argument("--model-version", default="maize_core_ssdlite")
    parser.add_argument("--min-green-fraction", type=float, default=0.03)
    parser.add_argument("--max-area-fraction", type=float, default=0.20)
    parser.add_argument("--max-aspect-ratio", type=float, default=4.0)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()

    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    model = ssdlite320_mobilenet_v3_large(
        weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2
    )
    model.load_state_dict(checkpoint["model"]); model.to(device).eval()

    connection = sqlite3.connect(DB)
    rows = connection.execute(
        """
        select t.id, t.data
        from task t
        where t.project_id=3 and t.id between ? and ?
          and not exists (
              select 1 from task_completion a
              where a.task_id=t.id and a.was_cancelled=0
          )
        order by t.id
        """,
        (args.first_task, args.last_task),
    ).fetchall()
    connection.close()

    payload = []
    with torch.no_grad():
        for task_id, data_json in rows:
            data = json.loads(data_json)
            path = MEDIA / data["image"].rsplit("/", 1)[-1]
            image = Image.open(path).convert("RGB")
            width, height = image.size
            pixels = np.asarray(image)
            prediction = model([pil_to_tensor(image).float().to(device) / 255])[0]
            results = []
            for box, score in zip(prediction["boxes"].cpu(), prediction["scores"].cpu()):
                score = float(score)
                if score < args.threshold:
                    continue
                x1, y1, x2, y2 = [float(value) for value in box]
                if x2 <= x1 or y2 <= y1:
                    continue
                box_width, box_height = x2 - x1, y2 - y1
                area_fraction = box_width * box_height / (width * height)
                aspect_ratio = max(box_width / box_height, box_height / box_width)
                if area_fraction > args.max_area_fraction or aspect_ratio > args.max_aspect_ratio:
                    continue
                left, top = max(0, int(x1)), max(0, int(y1))
                right, bottom = min(width, int(x2) + 1), min(height, int(y2) + 1)
                crop = pixels[top:bottom, left:right]
                if crop.size == 0:
                    continue
                red = crop[:, :, 0].astype(np.float32)
                green = crop[:, :, 1].astype(np.float32)
                blue = crop[:, :, 2].astype(np.float32)
                vegetation = (green > 55) & (green > red * 1.05) & (green > blue * 1.03)
                if float(vegetation.mean()) < args.min_green_fraction:
                    continue
                results.append(
                    {
                        "id": uuid.uuid4().hex[:10],
                        "from_name": "label",
                        "to_name": "image",
                        "type": "rectanglelabels",
                        "score": round(score, 5),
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
            payload.append(
                {"task": task_id, "score": args.threshold, "model_version": args.model_version, "result": results}
            )
            print(json.dumps({"task": task_id, "boxes": len(results)}), flush=True)

    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"tasks": len(payload), "boxes": sum(len(item["result"]) for item in payload)}))


if __name__ == "__main__":
    main()
