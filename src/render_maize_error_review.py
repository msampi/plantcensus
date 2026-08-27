#!/usr/bin/env python3
"""Render held-out maize detections as TP/FP/FN overlays and a contact sheet."""

import argparse
import json
import math
from pathlib import Path

import torch
from PIL import Image, ImageDraw, ImageFont
from torchvision.models.segmentation import lraspp_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor

from train_maize_center_heatmap import DATASET, peaks


def load_truth(label_path):
    truth = []
    for line in label_path.read_text(encoding="utf-8").splitlines():
        _, cx, cy, bw, bh = map(float, line.split())
        tolerance = max(7.0, min(28.0, math.hypot(bw, bh) * 384 * 0.28))
        truth.append([cx * 383, cy * 383, tolerance])
    return truth


def match(predicted, truth):
    matched = set()
    classified = []
    for x, y, score in predicted:
        options = [(math.hypot(x - tx, y - ty), tolerance, index)
                   for index, (tx, ty, tolerance) in enumerate(truth) if index not in matched]
        distance, tolerance, best = min(options, default=(float("inf"), 0, -1))
        if distance <= tolerance:
            matched.add(best)
            classified.append((x, y, score, "tp"))
        else:
            classified.append((x, y, score, "fp"))
    missed = [item for index, item in enumerate(truth) if index not in matched]
    return classified, missed


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--threshold", type=float, default=0.10)
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    size = int(checkpoint.get("size", 384))
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=1)
    model.load_state_dict(checkpoint["model"])
    model.to(device).eval()
    args.output.mkdir(parents=True, exist_ok=True)
    rows = []

    for path in sorted((DATASET / "test" / "images").glob("*")):
        original = Image.open(path).convert("RGB")
        resized = original.resize((size, size), Image.Resampling.BILINEAR)
        tensor = pil_to_tensor(resized).float().div(255).unsqueeze(0).to(device)
        with torch.no_grad():
            predicted = peaks(model(tensor)["out"], args.threshold)[0]
        truth = load_truth(DATASET / "test" / "labels" / f"{path.stem}.txt")
        classified, missed = match(predicted, truth)
        tp = sum(kind == "tp" for *_, kind in classified)
        fp = sum(kind == "fp" for *_, kind in classified)
        fn = len(missed)

        canvas = resized.copy()
        draw = ImageDraw.Draw(canvas)
        for x, y, score, kind in classified:
            color = "#32D74B" if kind == "tp" else "#FF3B30"
            radius = 6
            draw.ellipse((x-radius, y-radius, x+radius, y+radius), outline=color, width=3)
        for x, y, _ in missed:
            radius = 7
            draw.line((x-radius, y-radius, x+radius, y+radius), fill="#FFD60A", width=3)
            draw.line((x-radius, y+radius, x+radius, y-radius), fill="#FFD60A", width=3)
        draw.rectangle((0, 0, size, 29), fill=(0, 0, 0, 190))
        draw.text((7, 7), f"{path.stem}  TP {tp}  FP {fp}  FN {fn}", fill="white")
        output_path = args.output / f"{path.stem}.jpg"
        canvas.save(output_path, quality=92)
        precision = tp / max(tp + fp, 1)
        recall = tp / max(tp + fn, 1)
        f1 = 2 * precision * recall / max(precision + recall, 1e-9)
        rows.append({"image": path.name, "output": output_path.name, "tp": tp, "fp": fp,
                     "fn": fn, "precision": precision, "recall": recall, "f1": f1})

    rows.sort(key=lambda item: (item["f1"], -item["fn"], -item["fp"]))
    thumb_w, thumb_h = 384, 414
    columns = 4
    sheet = Image.new("RGB", (columns * thumb_w, math.ceil(len(rows) / columns) * thumb_h), "#171717")
    for index, item in enumerate(rows):
        tile = Image.open(args.output / item["output"]).convert("RGB")
        x = (index % columns) * thumb_w
        y = (index // columns) * thumb_h
        sheet.paste(tile, (x, y))
        ImageDraw.Draw(sheet).text((x + 7, y + 391),
                                   f"verde=acierto  rojo=falso  amarillo=omitida", fill="white")
    sheet.save(args.output / "contact_sheet.jpg", quality=92)
    (args.output / "report.json").write_text(json.dumps(rows, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"images": len(rows), "contact_sheet": str(args.output / "contact_sheet.jpg"),
                      "worst": rows[:5]}, indent=2))


if __name__ == "__main__":
    main()
