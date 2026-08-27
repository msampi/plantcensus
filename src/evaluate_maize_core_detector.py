#!/usr/bin/env python3
"""Select a confidence threshold on validation and report final held-out test metrics."""

import argparse
import json
import torch
from torch.utils.data import DataLoader
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large

from train_maize_core_detector import MaizeCoreDataset, collate, evaluate


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", default="models/maize_core_ssdlite/best.pt")
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    args = parser.parse_args()
    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    model = ssdlite320_mobilenet_v3_large(
        weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2
    )
    model.load_state_dict(checkpoint["model"]); model.to(device)
    validation = DataLoader(MaizeCoreDataset("validation"), batch_size=1, shuffle=False, num_workers=2, collate_fn=collate)
    test = DataLoader(MaizeCoreDataset("test"), batch_size=1, shuffle=False, num_workers=2, collate_fn=collate)
    candidates = []
    for threshold in (0.05, 0.08, 0.10, 0.15, 0.20, 0.25, 0.30, 0.40, 0.50):
        metrics = evaluate(model, validation, device, threshold)
        candidates.append({"threshold": threshold, **metrics})
        print(json.dumps({"split": "validation", **candidates[-1]}), flush=True)
    best = max(candidates, key=lambda item: item["f1"])
    test_metrics = evaluate(model, test, device, best["threshold"])
    print(json.dumps({"split": "test", "threshold": best["threshold"], **test_metrics}), flush=True)


if __name__ == "__main__":
    main()
