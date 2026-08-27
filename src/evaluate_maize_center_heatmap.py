#!/usr/bin/env python3
"""Evaluate a trained maize-center heatmap at multiple peak thresholds."""

import argparse
import json
from pathlib import Path

import torch
from torch.utils.data import DataLoader
from torchvision.models.segmentation import lraspp_mobilenet_v3_large

from train_maize_center_heatmap import CenterDataset, collate, evaluate


ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, default=ROOT / "models" / "maize_center_heatmap_v1" / "best.pt")
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    args = parser.parse_args()
    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    size = int(checkpoint.get("size", 384))
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=1)
    model.load_state_dict(checkpoint["model"]); model.to(device).eval()
    best_threshold = None; best_f1 = -1.0
    for threshold in (0.08, 0.10, 0.12, 0.15, 0.18, 0.20, 0.22, 0.25, 0.30):
        loader = DataLoader(CenterDataset("validation", size), batch_size=2, shuffle=False, num_workers=2, collate_fn=collate)
        metrics = evaluate(model, loader, device, threshold)
        print(json.dumps({"split": "validation", "threshold": threshold, **metrics}))
        if metrics["f1"] > best_f1:
            best_f1, best_threshold = metrics["f1"], threshold
    loader = DataLoader(CenterDataset("test", size), batch_size=2, shuffle=False, num_workers=2, collate_fn=collate)
    metrics = evaluate(model, loader, device, best_threshold)
    print(json.dumps({"split": "test", "threshold": best_threshold, **metrics}))


if __name__ == "__main__":
    main()
