#!/usr/bin/env python3
"""Train a commercially permissive maize/weed semantic segmenter."""

import argparse
import json
import os
import random
from pathlib import Path

os.environ.setdefault("TORCH_HOME", str(Path(__file__).resolve().parents[1] / ".torch-cache"))

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image
from torch.utils.data import DataLoader, Dataset
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.segmentation import lraspp_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor


ROOT = Path(__file__).resolve().parents[1]
DATASET_ROOT = ROOT / "dataset" / "maize_segmentation"
OUTPUT_ROOT = ROOT / "models" / "maize_lraspp"
CLASS_NAMES = ["background", "maize", "weed"]


class MaizeDataset(Dataset):
    def __init__(self, split: str, size: int, augment: bool = False):
        self.root = DATASET_ROOT / split
        self.images = sorted((self.root / "images").glob("*.png"))
        self.size = size
        self.augment = augment
        if not self.images:
            raise RuntimeError(f"No hay imágenes en {self.root / 'images'}")

    def __len__(self):
        return len(self.images)

    def __getitem__(self, index):
        image_path = self.images[index]
        mask_path = self.root / "masks" / image_path.name
        image = pil_to_tensor(Image.open(image_path).convert("RGB")).float() / 255.0
        mask = pil_to_tensor(Image.open(mask_path))[0].long()

        if self.augment:
            if random.random() < 0.5:
                image, mask = image.flip(-1), mask.flip(-1)
            if random.random() < 0.5:
                image, mask = image.flip(-2), mask.flip(-2)
            rotations = random.randrange(4)
            if rotations:
                image, mask = torch.rot90(image, rotations, (-2, -1)), torch.rot90(mask, rotations, (-2, -1))
            gain = random.uniform(0.88, 1.12)
            image = (image * gain).clamp(0, 1)

        image = F.interpolate(image.unsqueeze(0), (self.size, self.size), mode="bilinear", align_corners=False)[0]
        mask = F.interpolate(mask[None, None].float(), (self.size, self.size), mode="nearest")[0, 0].long()
        return image, mask, image_path.stem


def make_model():
    return lraspp_mobilenet_v3_large(
        weights=None,
        weights_backbone=MobileNet_V3_Large_Weights.DEFAULT,
        num_classes=len(CLASS_NAMES),
    )


def confusion_update(confusion, prediction, target):
    valid = (target >= 0) & (target < len(CLASS_NAMES))
    encoded = len(CLASS_NAMES) * target[valid] + prediction[valid]
    confusion += torch.bincount(encoded, minlength=len(CLASS_NAMES) ** 2).reshape(len(CLASS_NAMES), -1).cpu()


@torch.inference_mode()
def evaluate(model, loader, device):
    model.eval()
    confusion = torch.zeros((len(CLASS_NAMES), len(CLASS_NAMES)), dtype=torch.int64)
    for images, masks, _ in loader:
        predictions = model(images.to(device))["out"].argmax(1).cpu()
        confusion_update(confusion, predictions, masks)
    diagonal = confusion.diag().float()
    union = confusion.sum(0) + confusion.sum(1) - diagonal
    iou = diagonal / union.clamp_min(1)
    pixel_accuracy = diagonal.sum() / confusion.sum().clamp_min(1)
    return {
        "pixel_accuracy": float(pixel_accuracy),
        "mean_iou": float(iou.mean()),
        "iou_background": float(iou[0]),
        "iou_maize": float(iou[1]),
        "iou_weed": float(iou[2]),
    }


def save_preview(model, loader, device, output_path, limit=9):
    model.eval()
    colors = np.array([[0, 0, 0], [0, 220, 70], [240, 45, 45]], dtype=np.uint8)
    panels = []
    with torch.inference_mode():
        for images, masks, _ in loader:
            prediction = model(images.to(device))["out"].argmax(1).cpu()[0].numpy()
            image = (images[0].permute(1, 2, 0).numpy() * 255).astype(np.uint8)
            truth = masks[0].numpy()
            row = []
            for label in (truth, prediction):
                visual = image.astype(np.float32)
                active = label > 0
                visual[active] = visual[active] * 0.45 + colors[label][active] * 0.55
                row.append(np.clip(visual, 0, 255).astype(np.uint8))
            panels.append(np.concatenate(row, axis=1))
            if len(panels) >= limit:
                break
    Image.fromarray(np.concatenate(panels, axis=0)).save(output_path, quality=92)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--size", type=int, default=384)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--device", choices=("auto", "cuda", "cpu"), default="auto")
    parser.add_argument("--smoke-test", action="store_true")
    args = parser.parse_args()

    if args.device == "cuda" and not torch.cuda.is_available():
        raise SystemExit("CUDA no está disponible en esta sesión.")
    use_cuda = args.device == "cuda" or (args.device == "auto" and torch.cuda.is_available())
    device = torch.device("cuda" if use_cuda else "cpu")
    print(f"device={device}", flush=True)
    if use_cuda:
        print(f"gpu={torch.cuda.get_device_name(0)}", flush=True)

    train_data = MaizeDataset("train", args.size, augment=True)
    validation_data = MaizeDataset("validation", args.size)
    test_data = MaizeDataset("test", args.size)
    pin = use_cuda
    train_loader = DataLoader(train_data, batch_size=args.batch_size, shuffle=True, num_workers=args.workers, pin_memory=pin)
    validation_loader = DataLoader(validation_data, batch_size=args.batch_size, num_workers=args.workers, pin_memory=pin)
    test_loader = DataLoader(test_data, batch_size=args.batch_size, num_workers=args.workers, pin_memory=pin)

    model = make_model().to(device)
    # Median-frequency-inspired balancing from the prepared dataset statistics.
    class_weights = torch.tensor([0.22, 1.35, 1.0], device=device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=3e-4, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max(args.epochs, 1))
    scaler = torch.amp.GradScaler("cuda", enabled=use_cuda)
    OUTPUT_ROOT.mkdir(parents=True, exist_ok=True)

    if args.smoke_test:
        images, masks, _ = next(iter(train_loader))
        model.train()
        with torch.amp.autocast("cuda", enabled=use_cuda):
            output = model(images.to(device))["out"]
            loss = F.cross_entropy(output, masks.to(device), weight=class_weights)
        scaler.scale(loss).backward()
        print(f"smoke_loss={loss.item():.4f}")
        print("smoke_test=OK")
        return

    history = []
    best_iou = -1.0
    for epoch in range(1, args.epochs + 1):
        model.train()
        running_loss = 0.0
        for images, masks, _ in train_loader:
            optimizer.zero_grad(set_to_none=True)
            images, masks = images.to(device, non_blocking=True), masks.to(device, non_blocking=True)
            with torch.amp.autocast("cuda", enabled=use_cuda):
                output = model(images)["out"]
                loss = F.cross_entropy(output, masks, weight=class_weights)
            scaler.scale(loss).backward()
            scaler.step(optimizer)
            scaler.update()
            running_loss += loss.item()
        scheduler.step()
        metrics = evaluate(model, validation_loader, device)
        record = {"epoch": epoch, "loss": running_loss / len(train_loader), **metrics}
        history.append(record)
        print(json.dumps(record), flush=True)
        checkpoint = {
            "model": model.state_dict(),
            "epoch": epoch,
            "metrics": metrics,
            "class_names": CLASS_NAMES,
            "input_size": args.size,
            "architecture": "lraspp_mobilenet_v3_large",
        }
        torch.save(checkpoint, OUTPUT_ROOT / "last.pt")
        if metrics["mean_iou"] > best_iou:
            best_iou = metrics["mean_iou"]
            torch.save(checkpoint, OUTPUT_ROOT / "best.pt")
        (OUTPUT_ROOT / "history.json").write_text(json.dumps(history, indent=2) + "\n", encoding="utf-8")

    best = torch.load(OUTPUT_ROOT / "best.pt", map_location=device, weights_only=False)
    model.load_state_dict(best["model"])
    final = {"best_epoch": best["epoch"], "validation": best["metrics"], "test": evaluate(model, test_loader, device)}
    (OUTPUT_ROOT / "results.json").write_text(json.dumps(final, indent=2) + "\n", encoding="utf-8")
    save_preview(model, test_loader, device, OUTPUT_ROOT / "test_predictions.jpg")
    print(json.dumps(final), flush=True)


if __name__ == "__main__":
    main()
