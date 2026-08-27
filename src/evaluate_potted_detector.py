#!/usr/bin/env python3
"""Re-evaluate the trained detector while tuning deployment post-processing."""

import json
import torch
from torch.utils.data import DataLoader

from train_potted_detector import (
    OUTPUT,
    SeedlingDetectionDataset,
    collate,
    metrics,
    predict,
    save_preview,
    ssdlite320_mobilenet_v3_large,
    MobileNet_V3_Large_Weights,
)


device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
checkpoint = torch.load(OUTPUT / "best.pt", map_location=device, weights_only=False)
model = ssdlite320_mobilenet_v3_large(weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2).to(device)
model.load_state_dict(checkpoint["model"])
validation_loader = DataLoader(SeedlingDetectionDataset("validation"), batch_size=2, num_workers=0, collate_fn=collate)
test_loader = DataLoader(SeedlingDetectionDataset("test"), batch_size=2, num_workers=0, collate_fn=collate)
validation_predictions = predict(model, validation_loader, device)
sweep = [metrics(validation_predictions, confidence / 100, overlap / 100) for confidence in range(20, 61, 5) for overlap in range(15, 56, 5)]
selected = max(sweep, key=lambda item: (item["f1"], item["precision"], item["recall"]))
test_predictions = predict(model, test_loader, device)
test = metrics(test_predictions, selected["confidence"], selected["nms_iou"])
results = {"best_epoch": checkpoint["epoch"], "selected_threshold": selected["confidence"], "selected_nms_iou": selected["nms_iou"], "validation": selected, "test": test, "postprocessing_sweep": sweep}
(OUTPUT / "results.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
save_preview(test_predictions, selected["confidence"], OUTPUT / "test_predictions.jpg", selected["nms_iou"])
print(json.dumps(results))
