#!/usr/bin/env python3
"""Export the selected seedling segmenter for Android ONNX Runtime."""

from pathlib import Path

import onnx
import torch

from train_chard_mobile import make_model


ROOT = Path(__file__).resolve().parents[1]
CHECKPOINT = ROOT / "models" / "chard_mobile" / "best.pt"
OUTPUT = ROOT / "models" / "chard_mobile" / "seedling_segmenter.onnx"


class MobileOutput(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, image):
        return self.model(image)["out"]


def main():
    checkpoint = torch.load(CHECKPOINT, map_location="cpu", weights_only=False)
    size = int(checkpoint["input_size"])
    model = make_model()
    model.load_state_dict(checkpoint["model"])
    model.eval()
    wrapped = MobileOutput(model).eval()
    example = torch.zeros(1, 3, size, size)
    with torch.inference_mode():
        torch.onnx.export(
            wrapped,
            example,
            OUTPUT,
            input_names=["image"],
            output_names=["logits"],
            opset_version=17,
            do_constant_folding=True,
            dynamo=False,
        )
    graph = onnx.load(OUTPUT)
    onnx.checker.check_model(graph)
    print(f"output={OUTPUT}")
    print(f"size_mb={OUTPUT.stat().st_size / 1024**2:.2f}")
    print(f"input={size}x{size}")
    print("onnx_check=OK")


if __name__ == "__main__":
    main()
