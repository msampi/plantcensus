#!/usr/bin/env python3
"""Report per-image maize-center errors for a trained heatmap model."""

import argparse
import json
import math
from pathlib import Path

import torch
from torch.utils.data import DataLoader
from torchvision.models.segmentation import lraspp_mobilenet_v3_large

from train_maize_center_heatmap import CenterDataset, collate, peaks


ROOT = Path(__file__).resolve().parents[1]


def score_image(predicted, truth):
    matched = set()
    tp = fp = 0
    for x, y, _ in predicted:
        options = []
        for index, (tx, ty, tolerance) in enumerate(truth.tolist()):
            if index not in matched:
                options.append((math.hypot(x - tx, y - ty), tolerance, index))
        distance, tolerance, best = min(options, default=(float("inf"), 0, -1))
        if distance <= tolerance:
            tp += 1
            matched.add(best)
        else:
            fp += 1
    fn = len(truth) - len(matched)
    precision = tp / max(tp + fp, 1)
    recall = tp / max(tp + fn, 1)
    f1 = 2 * precision * recall / max(precision + recall, 1e-9)
    return {"tp": tp, "fp": fp, "fn": fn, "truth": len(truth), "predicted": len(predicted),
            "precision": precision, "recall": recall, "f1": f1}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--split", choices=("validation", "test"), default="test")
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
    loader = DataLoader(CenterDataset(args.split, size), batch_size=2, shuffle=False,
                        num_workers=2, collate_fn=collate)
    report = []
    with torch.no_grad():
        for images, _, truths, names in loader:
            predictions = peaks(model(images.to(device))["out"], args.threshold)
            for name, predicted, truth in zip(names, predictions, truths):
                report.append({"image": name, **score_image(predicted, truth)})
    report.sort(key=lambda item: (item["f1"], -item["truth"], -item["fn"]))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"split": args.split, "threshold": args.threshold,
                      "images": len(report), "worst": report[:15]}, indent=2))


if __name__ == "__main__":
    main()
