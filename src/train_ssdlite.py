#!/usr/bin/env python3
import argparse
import json
import os
import random
from pathlib import Path

os.environ.setdefault("TORCH_HOME", "/home/alexander/Documents/Codex/plantvision/.torch-cache")

import torch
from PIL import Image
from torch.utils.data import DataLoader, Dataset
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor


ROOT = Path("/home/alexander/Documents/Codex/plantvision")


class PlantDataset(Dataset):
    def __init__(self, split, augment=False):
        self.images_dir = ROOT / "dataset" / split / "images"
        self.labels_dir = ROOT / "dataset" / split / "labels"
        self.images = sorted(self.images_dir.glob("*.jpg"))
        self.augment = augment

    def __len__(self):
        return len(self.images)

    def __getitem__(self, index):
        image_path = self.images[index]
        image = Image.open(image_path).convert("RGB")
        width, height = image.size
        boxes = []
        label_path = self.labels_dir / f"{image_path.stem}.txt"
        for line in label_path.read_text(encoding="utf-8").splitlines():
            _, cx, cy, bw, bh = map(float, line.split())
            x1 = (cx - bw / 2) * width
            y1 = (cy - bh / 2) * height
            x2 = (cx + bw / 2) * width
            y2 = (cy + bh / 2) * height
            boxes.append([x1, y1, x2, y2])

        image_tensor = pil_to_tensor(image).float() / 255.0
        boxes_tensor = torch.tensor(boxes, dtype=torch.float32).reshape(-1, 4)
        if self.augment and random.random() < 0.5:
            image_tensor = image_tensor.flip(-1)
            if len(boxes_tensor):
                old_x1 = boxes_tensor[:, 0].clone()
                old_x2 = boxes_tensor[:, 2].clone()
                boxes_tensor[:, 0] = width - old_x2
                boxes_tensor[:, 2] = width - old_x1

        target = {
            "boxes": boxes_tensor,
            "labels": torch.ones((len(boxes_tensor),), dtype=torch.int64),
            "image_id": torch.tensor(index),
        }
        return image_tensor, target


def collate(batch):
    return tuple(zip(*batch))


def intersection_over_union(box_a, box_b):
    x1 = max(box_a[0], box_b[0])
    y1 = max(box_a[1], box_b[1])
    x2 = min(box_a[2], box_b[2])
    y2 = min(box_a[3], box_b[3])
    intersection = max(0, x2 - x1) * max(0, y2 - y1)
    area_a = max(0, box_a[2] - box_a[0]) * max(0, box_a[3] - box_a[1])
    area_b = max(0, box_b[2] - box_b[0]) * max(0, box_b[3] - box_b[1])
    return intersection / max(area_a + area_b - intersection, 1e-9)


@torch.no_grad()
def evaluate(model, loader, device, confidence=0.30):
    model.eval()
    true_positive = false_positive = false_negative = 0
    for images, targets in loader:
        predictions = model([image.to(device) for image in images])
        for prediction, target in zip(predictions, targets):
            predicted = prediction["boxes"][prediction["scores"] >= confidence].cpu().tolist()
            truth = target["boxes"].tolist()
            matched = set()
            for box in predicted:
                best_index = -1
                best_iou = 0
                for index, truth_box in enumerate(truth):
                    if index not in matched:
                        iou = intersection_over_union(box, truth_box)
                        if iou > best_iou:
                            best_index, best_iou = index, iou
                if best_iou >= 0.5:
                    true_positive += 1
                    matched.add(best_index)
                else:
                    false_positive += 1
            false_negative += len(truth) - len(matched)
    precision = true_positive / max(true_positive + false_positive, 1)
    recall = true_positive / max(true_positive + false_negative, 1)
    f1 = 2 * precision * recall / max(precision + recall, 1e-9)
    return {"precision": precision, "recall": recall, "f1": f1}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--device", choices=("auto", "cuda", "cpu"), default="auto")
    parser.add_argument("--smoke-test", action="store_true")
    args = parser.parse_args()

    if args.device == "cuda" and not torch.cuda.is_available():
        raise SystemExit("CUDA no está disponible. Ejecutá el script desde una terminal normal.")
    device = torch.device("cuda" if args.device == "cuda" or (args.device == "auto" and torch.cuda.is_available()) else "cpu")
    print(f"device={device}")
    if device.type == "cuda":
        print(f"gpu={torch.cuda.get_device_name(0)}")

    train_dataset = PlantDataset("train", augment=True)
    validation_dataset = PlantDataset("validation")
    train_loader = DataLoader(train_dataset, batch_size=args.batch_size, shuffle=True, num_workers=args.workers, collate_fn=collate)
    validation_loader = DataLoader(validation_dataset, batch_size=1, shuffle=False, num_workers=args.workers, collate_fn=collate)

    model = ssdlite320_mobilenet_v3_large(
        weights=None,
        weights_backbone=MobileNet_V3_Large_Weights.DEFAULT,
        num_classes=2,
    ).to(device)
    optimizer = torch.optim.SGD(model.parameters(), lr=0.002, momentum=0.9, weight_decay=5e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max(args.epochs, 1))
    scaler = torch.amp.GradScaler("cuda", enabled=device.type == "cuda")
    output_dir = ROOT / "models" / "ssdlite_mobilenetv3"
    output_dir.mkdir(parents=True, exist_ok=True)

    if args.smoke_test:
        for images, targets in train_loader:
            if any(len(target["boxes"]) for target in targets):
                break
        model.train()
        losses = model([image.to(device) for image in images], [{key: value.to(device) for key, value in target.items()} for target in targets])
        print("smoke_loss=" + str(round(sum(losses.values()).item(), 4)))
        print("smoke_test=OK")
        return

    history = []
    best_f1 = -1.0
    for epoch in range(1, args.epochs + 1):
        model.train()
        running_loss = 0.0
        for images, targets in train_loader:
            images = [image.to(device) for image in images]
            targets = [{key: value.to(device) for key, value in target.items()} for target in targets]
            optimizer.zero_grad(set_to_none=True)
            with torch.amp.autocast("cuda", enabled=device.type == "cuda"):
                losses = model(images, targets)
                loss = sum(losses.values())
            scaler.scale(loss).backward()
            scaler.step(optimizer)
            scaler.update()
            running_loss += loss.item()
        scheduler.step()
        metrics = evaluate(model, validation_loader, device)
        record = {"epoch": epoch, "loss": running_loss / len(train_loader), **metrics}
        history.append(record)
        print(json.dumps(record))

        checkpoint = {"model": model.state_dict(), "epoch": epoch, "metrics": metrics, "class_names": ["background", "diente_de_leon"]}
        torch.save(checkpoint, output_dir / "last.pt")
        if metrics["f1"] > best_f1:
            best_f1 = metrics["f1"]
            torch.save(checkpoint, output_dir / "best.pt")
        (output_dir / "history.json").write_text(json.dumps(history, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
