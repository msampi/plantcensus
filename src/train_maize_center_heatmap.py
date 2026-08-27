#!/usr/bin/env python3
"""Train a mobile heatmap model that locates one center per maize plant."""

import argparse
import json
import math
import os
import random
from pathlib import Path

os.environ.setdefault("TORCH_HOME", "/home/alexander/Documents/Codex/plantvision/.torch-cache")

import torch
import torch.nn.functional as F
from PIL import Image, ImageEnhance, ImageFilter
from torch.utils.data import DataLoader, Dataset
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.segmentation import lraspp_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor


ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "dataset" / "maize_core_detection"
OUTPUT = ROOT / "models" / "maize_center_heatmap"


def gaussian(target, cx, cy, sigma):
    radius = max(2, math.ceil(3 * sigma))
    x0, x1 = max(0, cx - radius), min(target.shape[1], cx + radius + 1)
    y0, y1 = max(0, cy - radius), min(target.shape[0], cy + radius + 1)
    if x0 >= x1 or y0 >= y1:
        return
    ys = torch.arange(y0, y1, dtype=torch.float32).view(-1, 1)
    xs = torch.arange(x0, x1, dtype=torch.float32).view(1, -1)
    patch = torch.exp(-((xs - cx) ** 2 + (ys - cy) ** 2) / (2 * sigma * sigma))
    target[y0:y1, x0:x1] = torch.maximum(target[y0:y1, x0:x1], patch)
    target[cy, cx] = 1.0


class CenterDataset(Dataset):
    def __init__(self, split, size=512, augment=False, center_sigma=2.5):
        self.images = sorted((DATASET / split / "images").glob("*"))
        self.labels = DATASET / split / "labels"
        self.size = size
        self.augment = augment
        self.center_sigma = center_sigma

    def __len__(self):
        return len(self.images)

    def __getitem__(self, index):
        path = self.images[index]
        image = Image.open(path).convert("RGB")
        centers = []
        label_path = self.labels / f"{path.stem}.txt"
        for line in label_path.read_text(encoding="utf-8").splitlines():
            _, cx, cy, bw, bh = map(float, line.split())
            centers.append([cx, cy, bw, bh])
        if self.augment:
            image = ImageEnhance.Brightness(image).enhance(random.uniform(0.78, 1.22))
            image = ImageEnhance.Contrast(image).enhance(random.uniform(0.82, 1.18))
            image = ImageEnhance.Color(image).enhance(random.uniform(0.65, 1.35))
            image = ImageEnhance.Sharpness(image).enhance(random.uniform(0.65, 1.45))
            if random.random() < 0.18:
                image = image.filter(ImageFilter.GaussianBlur(radius=random.uniform(0.25, 0.85)))
            if random.random() < 0.5:
                image = image.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
                for center in centers:
                    center[0] = 1.0 - center[0]
        image = image.resize((self.size, self.size), Image.Resampling.BILINEAR)
        tensor = pil_to_tensor(image).float() / 255.0
        target = torch.zeros((self.size, self.size), dtype=torch.float32)
        truth = []
        for cx, cy, bw, bh in centers:
            x = min(self.size - 1, max(0, round(cx * (self.size - 1))))
            y = min(self.size - 1, max(0, round(cy * (self.size - 1))))
            # The model predicts plant nuclei, not plant extent. A fixed target
            # prevents wider human boxes from creating broader or duplicated
            # heatmap peaks.
            gaussian(target, x, y, self.center_sigma)
            tolerance = max(7.0, min(28.0, math.hypot(bw, bh) * self.size * 0.28))
            truth.append([float(x), float(y), tolerance])
        return tensor, target.unsqueeze(0), torch.tensor(truth, dtype=torch.float32).reshape(-1, 3), path.name


def collate(batch):
    images, targets, truth, names = zip(*batch)
    return torch.stack(images), torch.stack(targets), truth, names


def focal_loss(logits, target):
    prediction = logits.sigmoid().clamp(1e-5, 1 - 1e-5)
    positive = target.eq(1).float()
    negative = target.lt(1).float()
    negative_weight = (1 - target).pow(4)
    positive_loss = torch.log(prediction) * (1 - prediction).pow(2) * positive
    negative_loss = torch.log(1 - prediction) * prediction.pow(2) * negative_weight * negative
    count = positive.sum()
    return -(positive_loss.sum() + negative_loss.sum()) / count.clamp(min=1)


def peaks(logits, threshold, kernel_size=19):
    probability = logits.sigmoid()
    if kernel_size % 2 != 1:
        raise ValueError("kernel_size debe ser impar")
    maximum = F.max_pool2d(probability, kernel_size=kernel_size, stride=1, padding=kernel_size // 2)
    keep = (probability >= threshold) & (probability == maximum)
    output = []
    for batch_index in range(probability.shape[0]):
        ys, xs = torch.where(keep[batch_index, 0])
        scores = probability[batch_index, 0, ys, xs]
        order = scores.argsort(descending=True)[:300]
        output.append([(float(xs[i]), float(ys[i]), float(scores[i])) for i in order])
    return output


@torch.no_grad()
def evaluate(model, loader, device, threshold=0.25):
    model.eval(); tp = fp = fn = 0
    for images, _, truths, _ in loader:
        logits = model(images.to(device))["out"]
        for predicted, truth in zip(peaks(logits, threshold), truths):
            matched = set()
            for x, y, _ in predicted:
                options = []
                for index, (tx, ty, tolerance) in enumerate(truth.tolist()):
                    if index not in matched:
                        options.append((math.hypot(x - tx, y - ty), tolerance, index))
                distance, tolerance, best = min(options, default=(float("inf"), 0, -1))
                if distance <= tolerance:
                    tp += 1; matched.add(best)
                else:
                    fp += 1
            fn += len(truth) - len(matched)
    precision = tp / max(tp + fp, 1)
    recall = tp / max(tp + fn, 1)
    return {
        "precision": precision,
        "recall": recall,
        "f1": 2 * precision * recall / max(precision + recall, 1e-9),
        "tp": tp,
        "fp": fp,
        "fn": fn,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--size", type=int, default=512)
    parser.add_argument("--learning-rate", type=float, default=8e-4)
    parser.add_argument("--threshold", type=float, default=0.25)
    parser.add_argument("--center-sigma", type=float, default=2.5)
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--output-dir", type=Path, default=OUTPUT)
    parser.add_argument("--init-checkpoint", type=Path)
    parser.add_argument("--smoke-test", action="store_true")
    args = parser.parse_args()

    if args.device == "cuda" and not torch.cuda.is_available():
        raise SystemExit("CUDA no está disponible")
    device = torch.device(args.device)
    train = DataLoader(CenterDataset("train", args.size, True, args.center_sigma), batch_size=args.batch_size, shuffle=True,
                       num_workers=args.workers, collate_fn=collate, drop_last=True)
    validation = DataLoader(CenterDataset("validation", args.size, False, args.center_sigma), batch_size=2, shuffle=False,
                            num_workers=args.workers, collate_fn=collate)
    model = lraspp_mobilenet_v3_large(
        weights=None, weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=1
    ).to(device)
    # Center heatmaps are extremely sparse. Start with a low foreground prior
    # instead of the default ~50%, which otherwise floods the first updates.
    torch.nn.init.zeros_(model.classifier.low_classifier.weight)
    torch.nn.init.zeros_(model.classifier.high_classifier.weight)
    torch.nn.init.constant_(model.classifier.low_classifier.bias, -1.1)
    torch.nn.init.constant_(model.classifier.high_classifier.bias, -1.1)
    if args.init_checkpoint:
        initial = torch.load(args.init_checkpoint, map_location=device, weights_only=False)
        model.load_state_dict(initial["model"])
        print(f"initialized_from={args.init_checkpoint}")
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.learning_rate, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max(args.epochs, 1))
    scaler = torch.amp.GradScaler("cuda", enabled=device.type == "cuda")
    args.output_dir.mkdir(parents=True, exist_ok=True)
    best = -1.0; history = []

    print(f"device={device} train={len(train.dataset)} validation={len(validation.dataset)} size={args.size}")
    for epoch in range(1, (1 if args.smoke_test else args.epochs) + 1):
        model.train(); running = 0.0
        for images, targets, _, _ in train:
            images, targets = images.to(device), targets.to(device)
            optimizer.zero_grad(set_to_none=True)
            with torch.amp.autocast("cuda", enabled=device.type == "cuda"):
                logits = model(images)["out"]
                loss = focal_loss(logits, targets)
            scaler.scale(loss).backward()
            scaler.step(optimizer); scaler.update(); running += float(loss)
            if args.smoke_test:
                break
        if args.smoke_test:
            print(f"smoke_loss={running:.5f}\nsmoke_test=OK")
            return
        scheduler.step()
        metrics = evaluate(model, validation, device, args.threshold)
        record = {"epoch": epoch, "loss": running / max(len(train), 1), **metrics}
        history.append(record); print(json.dumps(record), flush=True)
        checkpoint = {
            "model": model.state_dict(), "epoch": epoch, "metrics": metrics,
            "size": args.size, "threshold": args.threshold, "kind": "maize_center_heatmap",
            "center_sigma": args.center_sigma,
        }
        torch.save(checkpoint, args.output_dir / "last.pt")
        if metrics["f1"] > best:
            best = metrics["f1"]
            torch.save(checkpoint, args.output_dir / "best.pt")
        (args.output_dir / "history.json").write_text(json.dumps(history, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
