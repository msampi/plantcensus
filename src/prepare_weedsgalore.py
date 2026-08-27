#!/usr/bin/env python3
"""Prepare WeedsGalore RGB tiles and 3-class semantic masks.

The downloaded source remains untouched. Output masks use:
0 = background/soil, 1 = maize, 2 = weed (all weed species combined).
"""

import argparse
import json
import shutil
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_SOURCE = ROOT / "dataset" / "external" / "weedsgalore" / "weedsgalore-dataset"
DEFAULT_OUTPUT = ROOT / "dataset" / "maize_segmentation"
SPLIT_NAMES = {"train": "train", "val": "validation", "test": "test"}
COLORS = np.array(
    [
        [0, 0, 0],       # background
        [0, 210, 70],    # maize
        [240, 45, 45],   # weed
    ],
    dtype=np.uint8,
)


def load_band(path: Path) -> np.ndarray:
    band = np.asarray(Image.open(path), dtype=np.uint16)
    # The source is 16-bit. Keeping the most significant byte is deterministic
    # and preserves the relation between bands without per-image enhancement.
    return (band >> 8).astype(np.uint8)


def make_rgb(source: Path, sample_id: str) -> Image.Image:
    date = sample_id[:10]
    base = source / date / "images" / sample_id
    rgb = np.stack(
        [
            load_band(Path(f"{base}_R.png")),
            load_band(Path(f"{base}_G.png")),
            load_band(Path(f"{base}_B.png")),
        ],
        axis=-1,
    )
    return Image.fromarray(rgb, mode="RGB")


def load_mask(source: Path, sample_id: str) -> np.ndarray:
    date = sample_id[:10]
    original = np.asarray(Image.open(source / date / "semantics" / f"{sample_id}.png"))
    mask = original.copy().astype(np.uint8)
    mask[mask > 1] = 2
    return mask


def overlay(rgb: Image.Image, mask: np.ndarray) -> Image.Image:
    image = np.asarray(rgb).astype(np.float32)
    colored = COLORS[mask].astype(np.float32)
    vegetation = mask > 0
    image[vegetation] = image[vegetation] * 0.48 + colored[vegetation] * 0.52
    return Image.fromarray(np.clip(image, 0, 255).astype(np.uint8))


def create_preview(output: Path, samples: list[tuple[str, str]], limit: int = 12) -> None:
    chosen = samples[:limit]
    tile_size = 300
    label_height = 30
    columns = 3
    rows = (len(chosen) + columns - 1) // columns
    canvas = Image.new("RGB", (columns * tile_size, rows * (tile_size + label_height)), "white")
    draw = ImageDraw.Draw(canvas)
    for index, (split, sample_id) in enumerate(chosen):
        rgb = Image.open(output / split / "images" / f"{sample_id}.png").convert("RGB")
        mask = np.asarray(Image.open(output / split / "masks" / f"{sample_id}.png"))
        tile = overlay(rgb, mask).resize((tile_size, tile_size), Image.Resampling.BILINEAR)
        x = (index % columns) * tile_size
        y = (index // columns) * (tile_size + label_height)
        canvas.paste(tile, (x, y))
        draw.text((x + 7, y + tile_size + 7), f"{split} | {sample_id}", fill="black")
    canvas.save(output / "preview_overlays.jpg", quality=92)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, default=DEFAULT_SOURCE)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--overwrite", action="store_true")
    args = parser.parse_args()

    source = args.source.resolve()
    output = args.output.resolve()
    if not (source / "splits" / "train.txt").is_file():
        raise SystemExit(f"No se encontró el dataset original en {source}")
    if output.exists():
        if not args.overwrite:
            raise SystemExit(f"La salida ya existe: {output}. Usá --overwrite para regenerarla.")
        shutil.rmtree(output)

    output.mkdir(parents=True)
    counts = {}
    all_samples: list[tuple[str, str]] = []
    pixel_counts = np.zeros(3, dtype=np.int64)

    for official_name, output_name in SPLIT_NAMES.items():
        ids = (source / "splits" / f"{official_name}.txt").read_text(encoding="utf-8").splitlines()
        images_dir = output / output_name / "images"
        masks_dir = output / output_name / "masks"
        images_dir.mkdir(parents=True)
        masks_dir.mkdir(parents=True)
        for sample_id in ids:
            rgb = make_rgb(source, sample_id)
            mask = load_mask(source, sample_id)
            rgb.save(images_dir / f"{sample_id}.png", optimize=True)
            Image.fromarray(mask, mode="L").save(masks_dir / f"{sample_id}.png", optimize=True)
            pixel_counts += np.bincount(mask.ravel(), minlength=3)
            all_samples.append((output_name, sample_id))
        counts[output_name] = len(ids)

    metadata = {
        "name": "WeedsGalore RGB, PlantVision preparation",
        "task": "semantic_segmentation",
        "image_size": [600, 600],
        "classes": {"0": "background", "1": "maize", "2": "weed"},
        "source_semantic_mapping": "0=background, 1=maize, 2..5=weed species; 2..5 merged into weed",
        "source_bands": ["R", "G", "B", "RE", "NIR"],
        "prepared_bands": ["R", "G", "B"],
        "splits": counts,
        "pixel_counts": {str(i): int(value) for i, value in enumerate(pixel_counts)},
        "license": "CC BY 4.0",
        "source": "https://doi.org/10.5880/GFZ.1.4.2024.007",
    }
    (output / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    (output / "ATTRIBUTION.md").write_text(
        "# Attribution\n\n"
        "Derived from **WeedsGalore: A Multispectral and Multitemporal UAV-Based "
        "Dataset for Crop and Weed Segmentation in Agricultural Maize Fields**, "
        "Celikkan et al. (WACV 2025).\n\n"
        "Source: https://doi.org/10.5880/GFZ.1.4.2024.007  \n"
        "License: Creative Commons Attribution 4.0 International (CC BY 4.0).\n\n"
        "PlantVision conversion: the R/G/B 16-bit bands were converted to 8-bit RGB, "
        "and the four weed labels were merged into a single `weed` class.\n",
        encoding="utf-8",
    )
    create_preview(output, all_samples)
    print(json.dumps(metadata, indent=2))


if __name__ == "__main__":
    main()
