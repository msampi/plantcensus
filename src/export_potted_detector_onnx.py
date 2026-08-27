#!/usr/bin/env python3
"""Export the potted-seedling SSDLite detector for Android ONNX Runtime."""

import os
from pathlib import Path

os.environ.setdefault("TORCH_HOME", str(Path(__file__).resolve().parents[1] / ".torch-cache"))

import numpy as np
import onnx
import onnxruntime as ort
import torch
from PIL import Image
from torchvision.models import MobileNet_V3_Large_Weights
from torchvision.models.detection import ssdlite320_mobilenet_v3_large
from torchvision.transforms.functional import pil_to_tensor

ROOT = Path(__file__).resolve().parents[1]
CHECKPOINT = ROOT / "models" / "potted_ssdlite" / "best.pt"
OUTPUT = ROOT / "models" / "potted_ssdlite" / "potted_seedling_detector.onnx"
SAMPLE = next((ROOT / "dataset" / "potted_detection" / "test" / "images").glob("*.jpg"))


class MobileDetector(torch.nn.Module):
    def __init__(self, model):
        super().__init__(); self.model = model

    def forward(self, image):
        prediction = self.model([image[0]])[0]
        return prediction["boxes"], prediction["scores"]


checkpoint = torch.load(CHECKPOINT, map_location="cpu", weights_only=False)
model = ssdlite320_mobilenet_v3_large(
    weights=None,
    weights_backbone=MobileNet_V3_Large_Weights.DEFAULT,
    num_classes=2,
)
model.load_state_dict(checkpoint["model"]); model.eval()
wrapped = MobileDetector(model).eval()
example = torch.zeros(1, 3, 320, 320)
with torch.inference_mode():
    torch.onnx.export(
        wrapped,
        example,
        OUTPUT,
        input_names=["image"],
        output_names=["boxes", "scores"],
        opset_version=17,
        do_constant_folding=True,
        dynamo=False,
    )

graph = onnx.load(OUTPUT); onnx.checker.check_model(graph)
session = ort.InferenceSession(str(OUTPUT), providers=["CPUExecutionProvider"])
image = Image.open(SAMPLE).convert("RGB").resize((320, 320))
tensor = (pil_to_tensor(image).float() / 255.0).unsqueeze(0).numpy()
boxes, scores = session.run(None, {"image": tensor})
assert boxes.ndim == 2 and boxes.shape[1] == 4
assert scores.ndim == 1 and boxes.shape[0] == scores.shape[0]
print(f"output={OUTPUT}")
print(f"size_mb={OUTPUT.stat().st_size / 1024**2:.2f}")
print(f"boxes={boxes.shape} scores={scores.shape} max_score={float(np.max(scores)):.3f}")
print("onnx_check=OK")
