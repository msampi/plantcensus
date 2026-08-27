#!/usr/bin/env python3
import os
import random
from pathlib import Path


PROJECT = Path("/home/alexander/Documents/Codex/plantvision")
RAW = PROJECT / "dataset/raw"
SEED = 42

os.environ.setdefault("DJANGO_SETTINGS_MODULE", "core.settings.label_studio")

import django

django.setup()

from tasks.models import Annotation


def split_group(items):
    items = list(items)
    random.Random(SEED).shuffle(items)
    train_end = round(len(items) * 0.70)
    validation_end = train_end + round(len(items) * 0.15)
    return items[:train_end], items[train_end:validation_end], items[validation_end:]


annotations = list(
    Annotation.objects.filter(project_id=1, was_cancelled=False).select_related("task")
)
positive = [a for a in annotations if a.result]
negative = [a for a in annotations if not a.result]

positive_splits = split_group(positive)
negative_splits = split_group(negative)
split_names = ("train", "validation", "test")

manifest_lines = []
for index, split_name in enumerate(split_names):
    images_dir = PROJECT / "dataset" / split_name / "images"
    labels_dir = PROJECT / "dataset" / split_name / "labels"
    images_dir.mkdir(parents=True, exist_ok=True)
    labels_dir.mkdir(parents=True, exist_ok=True)

    split_annotations = positive_splits[index] + negative_splits[index]
    random.Random(SEED + index).shuffle(split_annotations)

    positives = 0
    boxes = 0
    for annotation in split_annotations:
        image_url = annotation.task.data["image"]
        filename = image_url.rsplit("/", 1)[-1]
        source = RAW / filename
        destination = images_dir / filename
        if not destination.exists():
            os.link(source, destination)

        label_lines = []
        for result in annotation.result or []:
            value = result["value"]
            center_x = (value["x"] + value["width"] / 2) / 100
            center_y = (value["y"] + value["height"] / 2) / 100
            width = value["width"] / 100
            height = value["height"] / 100
            label_lines.append(
                f"0 {center_x:.6f} {center_y:.6f} {width:.6f} {height:.6f}"
            )

        (labels_dir / f"{source.stem}.txt").write_text(
            "\n".join(label_lines) + ("\n" if label_lines else ""), encoding="utf-8"
        )
        positives += bool(label_lines)
        boxes += len(label_lines)

    manifest_lines.append(
        f"{split_name}: {len(split_annotations)} images, "
        f"{positives} positive, {len(split_annotations) - positives} negative, {boxes} boxes"
    )

(PROJECT / "dataset/dataset.yaml").write_text(
    "path: /home/alexander/Documents/Codex/plantvision/dataset\n"
    "train: train/images\n"
    "val: validation/images\n"
    "test: test/images\n\n"
    "names:\n"
    "  0: diente_de_leon\n",
    encoding="utf-8",
)
(PROJECT / "docs/dataset_split.txt").write_text(
    "PlantVision dataset split\n"
    f"Seed: {SEED}\n"
    "Class: 0 = diente_de_leon\n\n"
    + "\n".join(manifest_lines)
    + "\n",
    encoding="utf-8",
)

print("\n".join(manifest_lines))
