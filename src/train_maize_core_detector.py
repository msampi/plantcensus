#!/usr/bin/env python3
"""Train a commercially usable TorchVision SSDLite detector for maize cores."""

import argparse
import json
import os
import random
from pathlib import Path

os.environ.setdefault("TORCH_HOME", "/home/alexander/Documents/Codex/plantvision/.torch-cache")

import torch
from PIL import Image, ImageEnhance
from torch.utils.data import DataLoader, Dataset
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor


ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "dataset" / "maize_core_detection"
OUTPUT = ROOT / "models" / "maize_core_ssdlite"


class MaizeCoreDataset(Dataset):
    def __init__(self, split, augment=False):
        self.images = sorted((DATASET / split / "images").glob("*"))
        self.labels = DATASET / split / "labels"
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
        if self.augment:
            image = ImageEnhance.Brightness(image).enhance(random.uniform(0.82, 1.18))
            image = ImageEnhance.Contrast(image).enhance(random.uniform(0.85, 1.15))
        tensor = pil_to_tensor(image).float() / 255
        boxes = torch.tensor(boxes, dtype=torch.float32).reshape(-1, 4)
        if self.augment and random.random() < 0.5:
            tensor = tensor.flip(-1)
            old_x1, old_x2 = boxes[:, 0].clone(), boxes[:, 2].clone()
            boxes[:, 0], boxes[:, 2] = width - old_x2, width - old_x1
        return tensor, {"boxes": boxes, "labels": torch.ones(len(boxes), dtype=torch.int64), "image_id": torch.tensor(index)}


def collate(batch):
    return tuple(zip(*batch))


def iou(a, b):
    x1, y1, x2, y2 = max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])
    inter = max(0, x2 - x1) * max(0, y2 - y1)
    return inter / max((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter, 1e-9)


@torch.no_grad()
def evaluate(model, loader, device, confidence=0.25):
    model.eval(); tp = fp = fn = 0
    for images, targets in loader:
        predictions = model([image.to(device) for image in images])
        for prediction, target in zip(predictions, targets):
            predicted = prediction["boxes"][prediction["scores"] >= confidence].cpu().tolist()
            truth = target["boxes"].tolist(); matched = set()
            for box in predicted:
                candidates = [(iou(box, item), j) for j, item in enumerate(truth) if j not in matched]
                score, best = max(candidates, default=(0, -1))
                if score >= 0.4: tp += 1; matched.add(best)
                else: fp += 1
            fn += len(truth) - len(matched)
    precision = tp / max(tp + fp, 1); recall = tp / max(tp + fn, 1)
    return {"precision": precision, "recall": recall, "f1": 2 * precision * recall / max(precision + recall, 1e-9), "tp": tp, "fp": fp, "fn": fn}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=35)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--device", choices=("auto", "cuda", "cpu"), default="auto")
    parser.add_argument("--smoke-test", action="store_true")
    parser.add_argument("--output-dir", type=Path, default=OUTPUT)
    parser.add_argument("--init-checkpoint", type=Path)
    parser.add_argument("--learning-rate", type=float, default=0.0025)
    args = parser.parse_args()
    if args.device == "cuda" and not torch.cuda.is_available():
        raise SystemExit("CUDA no está disponible en este proceso.")
    device = torch.device("cuda" if args.device == "cuda" or (args.device == "auto" and torch.cuda.is_available()) else "cpu")
    print(f"device={device}")
    train = DataLoader(
        MaizeCoreDataset("train", True),
        batch_size=args.batch_size,
        shuffle=True,
        num_workers=args.workers,
        collate_fn=collate,
        # SSDLite contains BatchNorm layers that cannot train on a final
        # one-image batch with 1x1 feature maps.
        drop_last=True,
    )
    validation = DataLoader(MaizeCoreDataset("validation"), batch_size=1, shuffle=False, num_workers=args.workers, collate_fn=collate)
    model = ssdlite320_mobilenet_v3_large(weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2).to(device)
    if args.init_checkpoint:
        initial = torch.load(args.init_checkpoint, map_location=device, weights_only=False)
        model.load_state_dict(initial["model"])
        print(f"initialized_from={args.init_checkpoint}")
    optimizer = torch.optim.SGD(model.parameters(), lr=args.learning_rate, momentum=0.9, weight_decay=5e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max(args.epochs, 1))
    scaler = torch.amp.GradScaler("cuda", enabled=device.type == "cuda")
    output_dir = args.output_dir
    output_dir.mkdir(parents=True, exist_ok=True)
    best = -1.0; history = []
    for epoch in range(1, (1 if args.smoke_test else args.epochs) + 1):
        model.train(); total = 0.0
        for images, targets in train:
            images = [image.to(device) for image in images]
            targets = [{key: value.to(device) for key, value in target.items()} for target in targets]
            optimizer.zero_grad(set_to_none=True)
            with torch.amp.autocast("cuda", enabled=device.type == "cuda"):
                loss = sum(model(images, targets).values())
            scaler.scale(loss).backward(); scaler.step(optimizer); scaler.update(); total += loss.item()
            if args.smoke_test: break
        if args.smoke_test:
            print(f"smoke_loss={total:.4f}\nsmoke_test=OK"); return
        scheduler.step(); metrics = evaluate(model, validation, device)
        record = {"epoch": epoch, "loss": total / max(len(train), 1), **metrics}; history.append(record); print(json.dumps(record), flush=True)
        checkpoint = {"model": model.state_dict(), "epoch": epoch, "metrics": metrics, "class_names": ["background", "maize_core"]}
        torch.save(checkpoint, output_dir / "last.pt")
        if metrics["f1"] > best: best = metrics["f1"]; torch.save(checkpoint, output_dir / "best.pt")
        (output_dir / "history.json").write_text(json.dumps(history, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
