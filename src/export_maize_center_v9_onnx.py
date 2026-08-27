#!/usr/bin/env python3
"""Export the V9 maize-center heatmap for Android ONNX Runtime."""

from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
from torchvision.models.segmentation import lraspp_mobilenet_v3_large


ROOT = Path(__file__).resolve().parents[1]
CHECKPOINT = ROOT / "models" / "maize_center_heatmap_v9_march_video_split" / "best.pt"
OUTPUT = ROOT / "models" / "maize_center_heatmap_v9_march_video_split" / "maize_center_heatmap_v9.onnx"


class MobileHeatmap(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, image):
        return self.model(image)["out"]


def main():
    checkpoint = torch.load(CHECKPOINT, map_location="cpu", weights_only=False)
    size = int(checkpoint.get("size", 384))
    model = lraspp_mobilenet_v3_large(weights=None, weights_backbone=None, num_classes=1)
    model.load_state_dict(checkpoint["model"])
    wrapped = MobileHeatmap(model.eval()).eval()
    example = torch.zeros(1, 3, size, size)
    with torch.inference_mode():
        torch.onnx.export(
            wrapped, example, OUTPUT,
            input_names=["image"], output_names=["logits"],
            opset_version=17, do_constant_folding=True, dynamo=False,
        )
    graph = onnx.load(OUTPUT)
    onnx.checker.check_model(graph)
    session = ort.InferenceSession(str(OUTPUT), providers=["CPUExecutionProvider"])
    logits = session.run(None, {"image": np.zeros((1, 3, size, size), dtype=np.float32)})[0]
    assert logits.shape == (1, 1, size, size), logits.shape
    print(f"output={OUTPUT}")
    print(f"size_mb={OUTPUT.stat().st_size / 1024**2:.2f}")
    print(f"input={size}x{size} output={logits.shape}")
    print("onnx_check=OK")


if __name__ == "__main__":
    main()
