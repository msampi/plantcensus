#!/usr/bin/env python3
"""Train the temporary chard-seedling live segmentation model."""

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
DATA = ROOT / "dataset" / "chard_seedlings"
OUTPUT = ROOT / "models" / "chard_mobile"
CLASSES = ["background", "seedling"]


class SeedlingDataset(Dataset):
    def __init__(self, split, size=256, augment=False, repeats=1):
        self.root = DATA / split
        self.paths = sorted((self.root / "images").glob("*.jpg"))
        self.size = size
        self.augment = augment
        self.repeats = repeats

    def __len__(self):
        return len(self.paths) * self.repeats

    def __getitem__(self, index):
        path = self.paths[index % len(self.paths)]
        image = pil_to_tensor(Image.open(path).convert("RGB")).float() / 255.0
        mask = pil_to_tensor(Image.open(self.root / "masks" / f"{path.stem}.png"))[0].long()
        if self.augment:
            if random.random() < 0.5: image, mask = image.flip(-1), mask.flip(-1)
            if random.random() < 0.5: image, mask = image.flip(-2), mask.flip(-2)
            k = random.randrange(4)
            if k: image, mask = torch.rot90(image, k, (-2, -1)), torch.rot90(mask, k, (-2, -1))
            image = (image * random.uniform(0.75, 1.25)).clamp(0, 1)
            image = ((image - 0.5) * random.uniform(0.85, 1.2) + 0.5).clamp(0, 1)
        image = F.interpolate(image[None], (self.size, self.size), mode="bilinear", align_corners=False)[0]
        mask = F.interpolate(mask[None, None].float(), (self.size, self.size), mode="nearest")[0, 0].long()
        return image, mask


def make_model():
    return lraspp_mobilenet_v3_large(weights=None,
        weights_backbone=MobileNet_V3_Large_Weights.DEFAULT, num_classes=2)


@torch.inference_mode()
def evaluate(model, loader, device):
    model.eval(); confusion = torch.zeros((2,2), dtype=torch.int64)
    for images, masks in loader:
        prediction = model(images.to(device))["out"].argmax(1).cpu()
        encoded = 2 * masks.reshape(-1) + prediction.reshape(-1)
        confusion += torch.bincount(encoded, minlength=4).reshape(2,2)
    diagonal = confusion.diag().float()
    union = confusion.sum(0) + confusion.sum(1) - diagonal
    iou = diagonal / union.clamp_min(1)
    precision = diagonal[1] / confusion[:,1].sum().clamp_min(1)
    recall = diagonal[1] / confusion[1,:].sum().clamp_min(1)
    return {"mean_iou":float(iou.mean()), "background_iou":float(iou[0]),
            "seedling_iou":float(iou[1]), "seedling_precision":float(precision),
            "seedling_recall":float(recall)}


@torch.inference_mode()
def save_preview(model, loader, device, path):
    model.eval(); rows=[]
    for images, masks in loader:
        pred=model(images.to(device))["out"].argmax(1).cpu()[0].numpy()
        image=(images[0].permute(1,2,0).numpy()*255).astype(np.uint8)
        panels=[]
        for label in (masks[0].numpy(),pred):
            out=image.copy(); active=label>0
            out[active]=(out[active]*0.35+np.array([0,230,70])*0.65).astype(np.uint8)
            panels.append(out)
        rows.append(np.concatenate(panels,axis=1))
    Image.fromarray(np.concatenate(rows,axis=0)).save(path,quality=92)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--epochs",type=int,default=35)
    parser.add_argument("--size",type=int,default=256)
    parser.add_argument("--device",choices=("auto","cpu","cuda"),default="auto")
    args=parser.parse_args()
    use_cuda=args.device=="cuda" or (args.device=="auto" and torch.cuda.is_available())
    if args.device=="cuda" and not torch.cuda.is_available(): raise SystemExit("CUDA no disponible")
    device=torch.device("cuda" if use_cuda else "cpu"); print(f"device={device}",flush=True)
    train=DataLoader(SeedlingDataset("train",args.size,True,8),batch_size=8,shuffle=True,num_workers=0)
    validation=DataLoader(SeedlingDataset("validation",args.size),batch_size=2,num_workers=0)
    test=DataLoader(SeedlingDataset("test",args.size),batch_size=2,num_workers=0)
    model=make_model().to(device)
    optimizer=torch.optim.AdamW(model.parameters(),lr=4e-4,weight_decay=1e-4)
    scheduler=torch.optim.lr_scheduler.CosineAnnealingLR(optimizer,T_max=args.epochs)
    # Plant pixels are scarce and thin at this growth stage. Strong balancing
    # avoids a deceptively accurate model that predicts mostly background.
    weights=torch.tensor([0.08,1.0],device=device)
    scaler=torch.amp.GradScaler("cuda",enabled=use_cuda)
    OUTPUT.mkdir(parents=True,exist_ok=True); history=[]; best=-1
    for epoch in range(1,args.epochs+1):
        model.train(); total=0
        for images,masks in train:
            images,masks=images.to(device),masks.to(device); optimizer.zero_grad(set_to_none=True)
            with torch.amp.autocast("cuda",enabled=use_cuda):
                output=model(images)["out"]; loss=F.cross_entropy(output,masks,weight=weights)
            scaler.scale(loss).backward(); scaler.step(optimizer); scaler.update(); total+=loss.item()
        scheduler.step(); metrics=evaluate(model,validation,device)
        record={"epoch":epoch,"loss":total/len(train),**metrics}; history.append(record)
        print(json.dumps(record),flush=True)
        checkpoint={"model":model.state_dict(),"epoch":epoch,"metrics":metrics,
                    "class_names":CLASSES,"input_size":args.size,"architecture":"lraspp_mobilenet_v3_large"}
        torch.save(checkpoint,OUTPUT/"last.pt")
        if metrics["mean_iou"]>best: best=metrics["mean_iou"]; torch.save(checkpoint,OUTPUT/"best.pt")
        (OUTPUT/"history.json").write_text(json.dumps(history,indent=2)+"\n",encoding="utf-8")
    checkpoint=torch.load(OUTPUT/"best.pt",map_location=device,weights_only=False)
    model.load_state_dict(checkpoint["model"])
    results={"best_epoch":checkpoint["epoch"],"validation":checkpoint["metrics"],"test":evaluate(model,test,device)}
    (OUTPUT/"results.json").write_text(json.dumps(results,indent=2)+"\n",encoding="utf-8")
    save_preview(model,test,device,OUTPUT/"test_predictions.jpg")
    print(json.dumps(results),flush=True)


if __name__=="__main__": main()
