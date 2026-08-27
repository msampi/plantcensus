#!/usr/bin/env python3
"""Evaluate high-resolution tiled inference and a conservative blur gate."""

import argparse
import json
import math
from pathlib import Path

import cv2
import numpy as np
import torch
from PIL import Image
from torchvision.models.segmentation import lraspp_mobilenet_v3_large

from prelabel_maize_center_heatmap import tiled_detections
from train_maize_center_heatmap import DATASET


THRESHOLDS = (0.08, 0.10, 0.12, 0.15, 0.18, 0.20)


def truth_for(path):
    truth = []
    for line in path.read_text(encoding="utf-8").splitlines():
        _, cx, cy, bw, bh = map(float, line.split())
        tolerance = max(7.0, min(28.0, math.hypot(bw, bh) * 384 * 0.28))
        truth.append((cx, cy, tolerance))
    return truth


def blur_score(image):
    array = np.asarray(image.convert("RGB"))
    height, width = array.shape[:2]
    scale = min(1.0, 720.0 / max(width, height))
    if scale < 1:
        array = cv2.resize(array, (round(width * scale), round(height * scale)), interpolation=cv2.INTER_AREA)
    gray = cv2.cvtColor(array, cv2.COLOR_RGB2GRAY)
    return float(cv2.Laplacian(gray, cv2.CV_64F).var())


def score(predicted, truth, width, height):
    matched = set(); tp = fp = 0
    for x, y, confidence in predicted:
        px, py = x / max(width - 1, 1), y / max(height - 1, 1)
        options = []
        for index, (tx, ty, tolerance) in enumerate(truth):
            if index not in matched:
                distance = math.hypot((px - tx) * 383, (py - ty) * 383)
                options.append((distance, tolerance, index))
        distance, tolerance, best = min(options, default=(float("inf"), 0, -1))
        if distance <= tolerance:
            matched.add(best); tp += 1
        else:
            fp += 1
    return tp, fp, len(truth) - len(matched)


def metrics(rows, threshold, relative_blur_ratio=None):
    tp = fp = fn = deferred = 0
    accepted = []
    source_blur = {}
    for row in rows:
        source_blur.setdefault(row["source"], []).append(row["blur"])
    source_medians = {source: float(np.median(values)) for source, values in source_blur.items()}
    for row in rows:
        # A live camera has its own focus/detail baseline. Compare against the
        # recent frames from that same source instead of a global threshold,
        # which fails when cameras, resolution, soil texture or compression change.
        baseline = source_medians[row["source"]]
        can_gate = len(source_blur[row["source"]]) >= 3
        if relative_blur_ratio is not None and can_gate and row["blur"] < baseline * relative_blur_ratio:
            deferred += 1
            continue
        predicted = [item for item in row["predicted"] if item[2] >= threshold]
        values = score(predicted, row["truth"], row["width"], row["height"])
        tp += values[0]; fp += values[1]; fn += values[2]
        accepted.append({"image": row["image"], "blur": row["blur"],
                         "tp": values[0], "fp": values[1], "fn": values[2]})
    precision = tp / max(tp + fp, 1)
    recall = tp / max(tp + fn, 1)
    return {"threshold": threshold, "relative_blur_ratio": relative_blur_ratio,
            "accepted_images": len(accepted),
            "deferred_images": deferred, "precision": precision, "recall": recall,
            "f1": 2 * precision * recall / max(precision + recall, 1e-9),
            "tp": tp, "fp": fp, "fn": fn, "images": accepted}


def infer_split(model, split, size, device, overlap, merge_radius):
    metadata = json.loads((DATASET / "metadata.json").read_text(encoding="utf-8"))
    source_by_image = {}
    for item in metadata["manifest"]:
        task_id = item.get("task_id")
        if isinstance(task_id, int):
            source_by_image[f"task_{task_id}"] = item["source"]
    rows = []
    for path in sorted((DATASET / split / "images").glob("*")):
        image = Image.open(path).convert("RGB")
        with torch.no_grad():
            predicted = tiled_detections(model, image, size, device, min(THRESHOLDS), overlap, merge_radius)
        rows.append({"image": path.name, "source": source_by_image.get(path.stem, path.stem),
                     "width": image.width, "height": image.height,
                     "blur": blur_score(image), "predicted": predicted,
                     "truth": truth_for(DATASET / split / "labels" / f"{path.stem}.txt")})
    return rows


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--tile-overlap", type=float, default=0.35)
    parser.add_argument("--merge-radius", type=float, default=0.025)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    device = torch.device(args.device)
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    size = int(checkpoint.get("size", 384))
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=1)
    model.load_state_dict(checkpoint["model"]); model.to(device).eval()

    validation = infer_split(model, "validation", size, device, args.tile_overlap, args.merge_radius)
    threshold_results = [metrics(validation, threshold) for threshold in THRESHOLDS]
    peak_f1 = max(item["f1"] for item in threshold_results)
    # Several thresholds are effectively tied on validation. Prefer the most
    # conservative one within half an F1 point of the peak so the live system
    # does not trade a negligible validation gain for many field false alarms.
    near_best = [item for item in threshold_results if item["f1"] >= peak_f1 - 0.005]
    best = max(near_best, key=lambda item: item["threshold"])
    # Defer a frame only when its sharpness is less than 45% of the rolling
    # median for that same video. This transfers between cameras and soils.
    blur_ratio = 0.45
    validation_gated = metrics(validation, best["threshold"], blur_ratio)

    test = infer_split(model, "test", size, device, args.tile_overlap, args.merge_radius)
    test_sweep = [metrics(test, threshold) for threshold in THRESHOLDS]
    test_all = metrics(test, best["threshold"])
    test_gated = metrics(test, best["threshold"], blur_ratio)
    payload = {"method": "overlapping square tiles", "tile_overlap": args.tile_overlap,
               "merge_radius": args.merge_radius, "validation_sweep": threshold_results,
               "selected_threshold": best["threshold"], "relative_blur_ratio": blur_ratio,
               "validation_gated": validation_gated, "test_all": test_all,
               "test_sweep": test_sweep,
               "test_gated": test_gated,
               "test_blur_ranking": sorted(({"image": r["image"], "blur": r["blur"]} for r in test),
                                           key=lambda item: item["blur"])}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: payload[key] for key in ("selected_threshold", "relative_blur_ratio", "test_all", "test_gated")},
                     indent=2))


if __name__ == "__main__":
    main()
