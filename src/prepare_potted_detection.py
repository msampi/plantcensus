#!/usr/bin/env python3
"""Export Label Studio project 2 into a leakage-aware detection dataset."""

import itertools
import json
import os
import re
import shutil
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "dataset" / "potted_detection"
PROJECT_ID = 2

os.environ.setdefault("DJANGO_SETTINGS_MODULE", "core.settings.label_studio")

import django

django.setup()

from tasks.models import Annotation


def original_name(stored_name):
    return re.sub(r"^[0-9a-f]{8}-", "", Path(stored_name).name, count=1)


previous_splits = {}
metadata_path = OUTPUT / "metadata.json"
if metadata_path.exists():
    previous_metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
    previous_splits = {item["file"]: item["split"] for item in previous_metadata.get("manifest", [])}


def capture_time(filename):
    match = re.search(r"(\d{8}_\d{6})", filename)
    return datetime.strptime(match.group(1), "%Y%m%d_%H%M%S")


records = []
for annotation in Annotation.objects.filter(project_id=PROJECT_ID, was_cancelled=False).select_related(
    "task", "task__file_upload"
):
    upload = annotation.task.file_upload
    if upload is None:
        raise RuntimeError(f"Task {annotation.task_id} has no uploaded image")
    boxes = []
    for result in annotation.result or []:
        if result.get("type") != "rectanglelabels":
            continue
        value = result["value"]
        boxes.append(
            (
                (value["x"] + value["width"] / 2) / 100,
                (value["y"] + value["height"] / 2) / 100,
                value["width"] / 100,
                value["height"] / 100,
            )
        )
    records.append(
        {
            "task_id": annotation.task_id,
            "name": original_name(upload.file.name),
            "source": Path(upload.file.path),
            "time": capture_time(upload.file.name),
            "boxes": boxes,
            "force_train": original_name(upload.file.name).startswith("DIAG_RETRAIN_"),
        }
    )

records.sort(key=lambda item: (item["time"], item["name"]))
groups = []
for record in records:
    if not groups or (record["time"] - groups[-1][-1]["time"]).total_seconds() > 10:
        groups.append([])
    groups[-1].append(record)


def choose_groups(candidates, target):
    best = None
    for size in range(1, len(candidates) + 1):
        for selection in itertools.combinations(candidates, size):
            count = sum(len(groups[index]) for index in selection)
            negatives = sum(not item["boxes"] for index in selection for item in groups[index])
            score = abs(count - target) + (0 if negatives else 2)
            candidate = (score, abs(count - target), size, selection)
            if best is None or candidate < best:
                best = candidate
    return set(best[-1])


all_groups = set(range(len(groups)))
forced_train_groups = {index for index, group in enumerate(groups) if any(item["force_train"] for item in group)}
splittable_groups = all_groups - forced_train_groups
test_groups = choose_groups(sorted(splittable_groups), round(len(records) * 0.15))
validation_groups = choose_groups(sorted(splittable_groups - test_groups), round(len(records) * 0.15))
train_groups = all_groups - validation_groups - test_groups
assignment = {index: "train" for index in train_groups}
assignment.update({index: "validation" for index in validation_groups})
assignment.update({index: "test" for index in test_groups})

if OUTPUT.exists():
    shutil.rmtree(OUTPUT)

statistics = {}
manifest = []
for split in ("train", "validation", "test"):
    (OUTPUT / split / "images").mkdir(parents=True)
    (OUTPUT / split / "labels").mkdir(parents=True)

for group_index, group in enumerate(groups):
    for record in group:
        split = "train" if record["force_train"] else previous_splits.get(record["name"], assignment[group_index])
        destination = OUTPUT / split / "images" / record["name"]
        os.link(record["source"], destination)
        lines = ["0 " + " ".join(f"{number:.6f}" for number in box) for box in record["boxes"]]
        (OUTPUT / split / "labels" / f"{destination.stem}.txt").write_text(
            "\n".join(lines) + ("\n" if lines else ""), encoding="utf-8"
        )
        manifest.append({"task_id": record["task_id"], "file": record["name"], "split": split, "boxes": len(lines), "group": group_index})

for split in ("train", "validation", "test"):
    subset = [item for item in manifest if item["split"] == split]
    statistics[split] = {
        "images": len(subset),
        "positive_images": sum(item["boxes"] > 0 for item in subset),
        "negative_images": sum(item["boxes"] == 0 for item in subset),
        "boxes": sum(item["boxes"] for item in subset),
        "groups": sorted({item["group"] for item in subset}),
    }

(OUTPUT / "dataset.yaml").write_text(
    f"path: {OUTPUT}\ntrain: train/images\nval: validation/images\ntest: test/images\n\nnames:\n  0: seedling\n",
    encoding="utf-8",
)
(OUTPUT / "metadata.json").write_text(
    json.dumps(
        {
            "source": "PlantCensus Label Studio project 2",
            "class": "seedling",
            "split_policy": "capture sequences separated by gaps over 10 seconds remain intact",
            "forced_train_policy": "DIAG_RETRAIN sequences are training-only; the complete diagnostic replay remains the independent field benchmark",
            "statistics": statistics,
            "manifest": manifest,
        },
        indent=2,
    )
    + "\n",
    encoding="utf-8",
)
print(json.dumps(statistics, indent=2))
