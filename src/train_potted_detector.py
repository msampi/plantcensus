#!/usr/bin/env python3
"""Train the experimental potted-seedling mobile detector."""

import argparse
import json
import os
import random
from pathlib import Path

os.environ.setdefault("TORCH_HOME", str(Path(__file__).resolve().parents[1] / ".torch-cache"))

import torch
from PIL import Image, ImageDraw
from torch.utils.data import DataLoader, Dataset
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large
from torchvision.ops import nms
from torchvision.transforms.functional import pil_to_tensor

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "dataset" / "potted_detection"
OUTPUT = ROOT / "models" / "potted_ssdlite"


class SeedlingDetectionDataset(Dataset):
    def __init__(self, split, augment=False):
        self.images = sorted((DATA / split / "images").glob("*.jpg"))
        self.labels = DATA / split / "labels"
        self.augment = augment

    def __len__(self):
        return len(self.images)

    def __getitem__(self, index):
        path = self.images[index]
        image = Image.open(path).convert("RGB")
        width, height = image.size
        boxes = []
        for line in (self.labels / f"{path.stem}.txt").read_text(encoding="utf-8").splitlines():
            _, cx, cy, bw, bh = map(float, line.split())
            boxes.append([(cx - bw / 2) * width, (cy - bh / 2) * height, (cx + bw / 2) * width, (cy + bh / 2) * height])
        image = pil_to_tensor(image).float() / 255.0
        boxes = torch.tensor(boxes, dtype=torch.float32).reshape(-1, 4)
        if self.augment:
            if random.random() < 0.5:
                image = image.flip(-1)
                if len(boxes):
                    left, right = boxes[:, 0].clone(), boxes[:, 2].clone()
                    boxes[:, 0], boxes[:, 2] = width - right, width - left
            image = (image * random.uniform(0.82, 1.18)).clamp(0, 1)
            image = ((image - 0.5) * random.uniform(0.85, 1.15) + 0.5).clamp(0, 1)
        return image, {"boxes": boxes, "labels": torch.ones(len(boxes), dtype=torch.int64), "image_id": torch.tensor(index)}, path.name


def collate(batch):
    return tuple(zip(*batch))


def iou(a, b):
    x1, y1, x2, y2 = max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])
    intersection = max(0, x2 - x1) * max(0, y2 - y1)
    area_a, area_b = max(0, a[2] - a[0]) * max(0, a[3] - a[1]), max(0, b[2] - b[0]) * max(0, b[3] - b[1])
    return intersection / max(area_a + area_b - intersection, 1e-9)


@torch.inference_mode()
def predict(model, loader, device):
    model.eval(); output = []
    for images, targets, names in loader:
        predictions = model([image.to(device) for image in images])
        for prediction, target, name in zip(predictions, targets, names):
            output.append({"name": name, "boxes": prediction["boxes"].cpu(), "scores": prediction["scores"].cpu(), "truth": target["boxes"]})
    return output


def selected_boxes(item, confidence, nms_iou=0.35):
    mask = item["scores"] >= confidence
    boxes, scores = item["boxes"][mask], item["scores"][mask]
    if not len(boxes):
        return boxes, scores
    keep = nms(boxes, scores, nms_iou)
    return boxes[keep], scores[keep]


def metrics(predictions, confidence, nms_iou=0.35):
    tp = fp = fn = 0
    for item in predictions:
        proposed = selected_boxes(item, confidence, nms_iou)[0].tolist()
        truth = item["truth"].tolist(); matched = set()
        for box in proposed:
            choices = [(iou(box, target), index) for index, target in enumerate(truth) if index not in matched]
            best_iou, best_index = max(choices, default=(0, -1))
            if best_iou >= 0.5: tp += 1; matched.add(best_index)
            else: fp += 1
        fn += len(truth) - len(matched)
    precision, recall = tp / max(tp + fp, 1), tp / max(tp + fn, 1)
    return {"confidence": confidence, "nms_iou": nms_iou, "precision": precision, "recall": recall, "f1": 2 * precision * recall / max(precision + recall, 1e-9), "true_positive": tp, "false_positive": fp, "false_negative": fn}


def save_preview(predictions, confidence, path, nms_iou=0.35):
    rows = []
    for item in predictions[:8]:
        image = Image.open(DATA / "test" / "images" / item["name"]).convert("RGB")
        image.thumbnail((640, 420)); sx, sy = image.width / Image.open(DATA / "test" / "images" / item["name"]).width, image.height / Image.open(DATA / "test" / "images" / item["name"]).height
        draw = ImageDraw.Draw(image)
        boxes, scores = selected_boxes(item, confidence, nms_iou)
        for box, score in zip(boxes, scores):
            coords = [box[0].item()*sx, box[1].item()*sy, box[2].item()*sx, box[3].item()*sy]
            draw.rectangle(coords, outline="#45e53c", width=4); draw.text((coords[0], max(0, coords[1]-14)), f"{score:.2f}", fill="#45e53c")
        rows.append(image)
    width = max(image.width for image in rows); height = sum(image.height for image in rows)
    sheet = Image.new("RGB", (width, height), "white"); y = 0
    for image in rows: sheet.paste(image, (0, y)); y += image.height
    sheet.save(path, quality=90)


def main():
    parser = argparse.ArgumentParser(); parser.add_argument("--epochs", type=int, default=25); parser.add_argument("--batch-size", type=int, default=4); parser.add_argument("--device", choices=("auto", "cuda", "cpu"), default="auto"); args = parser.parse_args()
    use_cuda = args.device == "cuda" or (args.device == "auto" and torch.cuda.is_available())
    if args.device == "cuda" and not torch.cuda.is_available(): raise SystemExit("CUDA no disponible")
    device = torch.device("cuda" if use_cuda else "cpu"); print(f"device={device}", flush=True)
    train = DataLoader(SeedlingDetectionDataset("train", True), batch_size=args.batch_size, shuffle=True, num_workers=0, collate_fn=collate)
    validation = DataLoader(SeedlingDetectionDataset("validation"), batch_size=2, num_workers=0, collate_fn=collate)
    test = DataLoader(SeedlingDetectionDataset("test"), batch_size=2, num_workers=0, collate_fn=collate)
    model = ssdlite320_mobilenet_v3_large(weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=3e-4, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=args.epochs)
    scaler = torch.amp.GradScaler("cuda", enabled=use_cuda); OUTPUT.mkdir(parents=True, exist_ok=True)
    history = []; best_f1 = -1
    for epoch in range(1, args.epochs + 1):
        model.train(); total = 0
        for images, targets, _ in train:
            images = [image.to(device) for image in images]; targets = [{key: value.to(device) for key, value in target.items()} for target in targets]
            optimizer.zero_grad(set_to_none=True)
            with torch.amp.autocast("cuda", enabled=use_cuda): loss = sum(model(images, targets).values())
            scaler.scale(loss).backward(); scaler.step(optimizer); scaler.update(); total += loss.item()
        scheduler.step(); prediction = predict(model, validation, device); score = metrics(prediction, 0.25)
        record = {"epoch": epoch, "loss": total / len(train), **score}; history.append(record); print(json.dumps(record), flush=True)
        checkpoint = {"model": model.state_dict(), "epoch": epoch, "metrics": score, "class_names": ["background", "seedling"], "architecture": "ssdlite320_mobilenet_v3_large"}
        torch.save(checkpoint, OUTPUT / "last.pt")
        if score["f1"] > best_f1: best_f1 = score["f1"]; torch.save(checkpoint, OUTPUT / "best.pt")
        (OUTPUT / "history.json").write_text(json.dumps(history, indent=2) + "\n", encoding="utf-8")
    checkpoint = torch.load(OUTPUT / "best.pt", map_location=device, weights_only=False); model.load_state_dict(checkpoint["model"])
    validation_predictions = predict(model, validation, device)
    threshold_results = [metrics(validation_predictions, round(value / 100, 2), round(nms_value / 100, 2)) for value in range(10, 71, 5) for nms_value in range(15, 56, 5)]
    selected = max(threshold_results, key=lambda item: (item["f1"], item["precision"], item["recall"]))
    test_predictions = predict(model, test, device); test_metrics = metrics(test_predictions, selected["confidence"], selected["nms_iou"])
    results = {"best_epoch": checkpoint["epoch"], "selected_threshold": selected["confidence"], "selected_nms_iou": selected["nms_iou"], "validation": selected, "test": test_metrics, "threshold_sweep": threshold_results}
    (OUTPUT / "results.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8"); save_preview(test_predictions, selected["confidence"], OUTPUT / "test_predictions.jpg", selected["nms_iou"]); print(json.dumps(results), flush=True)


if __name__ == "__main__": main()
