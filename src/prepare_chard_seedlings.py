#!/usr/bin/env python3
"""Create weak plant masks for the chard-seedling mobile proof of concept.

These masks identify green vegetation, not botanical identity. They are suitable
only for validating the phone inference pipeline before manual annotations exist.
"""

import json
import random
import shutil
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter


ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "dataset" / "raw"
OUTPUT = ROOT / "dataset" / "chard_seedlings"


def vegetation_mask(image: Image.Image) -> np.ndarray:
    rgb = np.asarray(image.convert("RGB"), dtype=np.int16)
    hsv = np.asarray(image.convert("HSV"), dtype=np.uint8)
    red, green, blue = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    hue, saturation = hsv[..., 0], hsv[..., 1]
    excess_green = 2 * green - red - blue
    mask = (
        (hue >= 34) & (hue <= 108)
        & (saturation >= 34)
        & (green >= 38)
        & (green * 100 >= red * 103)
        & (green * 100 >= blue * 90)
        & (excess_green >= 12)
    )
    cleaned = Image.fromarray((mask * 255).astype(np.uint8), mode="L")
    cleaned = cleaned.filter(ImageFilter.MaxFilter(5)).filter(ImageFilter.MinFilter(5))
    cleaned = cleaned.filter(ImageFilter.MinFilter(3)).filter(ImageFilter.MaxFilter(3))
    return (np.asarray(cleaned) > 127).astype(np.uint8)


def main():
    files = sorted(RAW.glob("PlantVision_*.jpg"))
    if len(files) < 10:
        raise SystemExit("Se necesitan al menos 10 fotos PlantVision en dataset/raw")
    if OUTPUT.exists():
        shutil.rmtree(OUTPUT)

    shuffled = files[:]
    random.Random(23082026).shuffle(shuffled)
    split_at = {"train": shuffled[:10], "validation": shuffled[10:12], "test": shuffled[12:]}
    coverage = {}
    previews = []
    colors = np.array([0, 215, 70], dtype=np.uint8)

    for split, paths in split_at.items():
        (OUTPUT / split / "images").mkdir(parents=True)
        (OUTPUT / split / "masks").mkdir(parents=True)
        coverage[split] = []
        for path in paths:
            image = Image.open(path).convert("RGB")
            mask = vegetation_mask(image)
            image.save(OUTPUT / split / "images" / path.name, quality=95)
            Image.fromarray(mask, mode="L").save(OUTPUT / split / "masks" / f"{path.stem}.png")
            ratio = float(mask.mean())
            coverage[split].append({"image": path.name, "plant_fraction": round(ratio, 6)})

            view = image.copy()
            view.thumbnail((230, 510))
            small_mask = Image.fromarray(mask * 255).resize(view.size, Image.Resampling.NEAREST)
            array = np.asarray(view).copy()
            active = np.asarray(small_mask) > 0
            array[active] = (array[active] * 0.42 + colors * 0.58).astype(np.uint8)
            previews.append((split, path.stem, Image.fromarray(array)))

    metadata = {
        "task": "binary_semantic_segmentation",
        "classes": {"0": "background", "1": "chard_seedling_proxy"},
        "annotation_method": "automatic green-vegetation weak masks",
        "warning": "Prototype masks detect green vegetation, not botanical chard identity.",
        "splits": {key: len(value) for key, value in split_at.items()},
        "coverage": coverage,
    }
    (OUTPUT / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")

    width, tile_height, columns = 250, 545, 4
    rows = (len(previews) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * width, rows * tile_height), "#dddddd")
    draw = ImageDraw.Draw(sheet)
    for index, (split, stem, preview) in enumerate(previews):
        x, y = (index % columns) * width, (index // columns) * tile_height
        sheet.paste(preview, (x + (width - preview.width) // 2, y))
        draw.text((x + 6, y + 512), f"{split} | {stem[-6:]}", fill="black")
    sheet.save(OUTPUT / "mask_preview.jpg", quality=90)
    print(json.dumps(metadata["splits"]))


if __name__ == "__main__":
    main()
