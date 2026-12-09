#!/usr/bin/env python3
"""Export confirmed Label Studio maize annotations as a grouped detection dataset."""

import json
import os
import random
import shutil
import sqlite3
from pathlib import Path

import numpy as np
from PIL import Image


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MEDIA = ROOT / "label-studio-data" / "media" / "upload" / "3"
OUTPUT = ROOT / "dataset" / "maize_core_detection"
PROJECT_ID = 3
SEED = 20260825
# Never infer background from an incompletely annotated positive frame. A crop
# that does not overlap a marked centre can still contain a missed maize plant,
# which would train the exact target as background. Use only human-confirmed
# complete negative images.
NEGATIVE_CROPS_PER_IMAGE = 0


def allocate(groups):
    rng = random.Random(SEED)
    keys = list(groups)
    rng.shuffle(keys)
    keys.sort(key=lambda key: len(groups[key]), reverse=True)
    target = {"train": 0.70, "validation": 0.15, "test": 0.15}
    assignment = {}
    counts = {split: 0 for split in target}
    total = sum(len(items) for items in groups.values())
    for key in keys:
        split = min(target, key=lambda name: counts[name] / max(target[name] * total, 1))
        assignment[key] = split
        counts[split] += len(groups[key])
    return assignment


connection = sqlite3.connect(DB)
rows = connection.execute(
    """
    select a.task_id, a.result, t.data
    from task_completion a
    join task t on t.id=a.task_id
    where a.project_id=? and a.was_cancelled=0
    order by a.task_id
    """,
    (PROJECT_ID,),
).fetchall()
connection.close()

records = []
for task_id, result_json, data_json in rows:
    data = json.loads(data_json)
    source = data.get("source") or f"single_task_{task_id}"
    stored_name = data["image"].rsplit("/", 1)[-1]
    source_path = MEDIA / stored_name
    if not source_path.exists():
        raise FileNotFoundError(source_path)
    boxes = []
    has_uncertain_cluster = False
    for result in json.loads(result_json):
        value = result["value"]
        if result.get("type") == "keypointlabels" and value.get("keypointlabels") == ["maize_center"]:
            boxes.append((value["x"] / 100, value["y"] / 100, 0.02, 0.02))
            continue
        if result.get("type") != "rectanglelabels":
            continue
        if value.get("rectanglelabels") == ["uncertain_cluster"]:
            has_uncertain_cluster = True
            continue
        # Ambiguous clusters are review aids, not individual maize instances.
        # Training them as maize boxes teaches the detector to duplicate or
        # enlarge detections around groups of overlapping plants.
        if value.get("rectanglelabels") != ["maize_seedling"]:
            continue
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
            "task_id": task_id,
            "source": source,
            "source_path": source_path,
            "boxes": boxes,
            "declared_split": data.get("split"),
            "has_uncertain_cluster": has_uncertain_cluster,
        }
    )

# A cluster explicitly marked as uncertain means that the image contains
# plants whose individual centres cannot be annotated reliably. Keeping such
# an image would silently teach those unlabelled plants as background. Exclude
# the complete frame until it receives an unambiguous review.
excluded_uncertain = [record for record in records if record["has_uncertain_cluster"]]
records = [record for record in records if not record["has_uncertain_cluster"]]


def intersection_fraction(candidate, box):
    x1, y1, x2, y2 = candidate
    bx1, by1, bx2, by2 = box
    overlap = max(0.0, min(x2, bx2) - max(x1, bx1)) * max(0.0, min(y2, by2) - max(y1, by1))
    return overlap / max((x2 - x1) * (y2 - y1), 1e-9)


def background_candidates(record):
    """Find hard background crops that do not touch any confirmed plant."""
    image = Image.open(record["source_path"]).convert("RGB")
    width, height = image.size
    side = max(160, round(min(width, height) * 0.32))
    side = min(side, width, height)
    plant_boxes = []
    for cx, cy, bw, bh in record["boxes"]:
        margin_x, margin_y = 0.025, 0.025
        plant_boxes.append(
            (
                max(0.0, cx - bw / 2 - margin_x),
                max(0.0, cy - bh / 2 - margin_y),
                min(1.0, cx + bw / 2 + margin_x),
                min(1.0, cy + bh / 2 + margin_y),
            )
        )
    choices = []
    for gy in range(5):
        for gx in range(5):
            left = round((width - side) * gx / 4)
            top = round((height - side) * gy / 4)
            normalized = (left / width, top / height, (left + side) / width, (top + side) / height)
            if any(intersection_fraction(normalized, box) > 0 for box in plant_boxes):
                continue
            crop = image.crop((left, top, left + side, top + side))
            pixels = np.asarray(crop, dtype=np.float32)
            red, green, blue = pixels[:, :, 0], pixels[:, :, 1], pixels[:, :, 2]
            compatible_green = ((green > red * 1.03) & (green > blue * 1.02) & (green > 45)).mean()
            texture = pixels.std() / 64.0
            score = float(texture + 5.0 * compatible_green)
            choices.append((score, left, top, crop))
    choices.sort(reverse=True, key=lambda item: item[0])
    return choices[:NEGATIVE_CROPS_PER_IMAGE]

groups = {}
for record in records:
    groups.setdefault(record["source"], []).append(record)

# Respect the split declared when the frame was imported. The same source
# video must stay wholly inside that split; random reassignment previously put
# some training scenes (for example task 199) into test and prevented the
# model from learning their visual style.
assignment = {}
for source, items in groups.items():
    declared = {item["declared_split"] for item in items if item["declared_split"]}
    if len(declared) > 1:
        raise RuntimeError(f"El video {source} aparece en divisiones incompatibles: {sorted(declared)}")
    assignment[source] = next(iter(declared), None)
    if assignment[source] not in {"train", "validation", "test"}:
        raise RuntimeError(f"La fuente {source} no tiene una división válida")

# Background examples are valuable hard negatives, but too many can dominate
# a small detector and make it suppress real seedlings. Keep them near 25% of
# confirmed images, distributed independently inside every source group.
negative_task_ids = set()
for source, items in groups.items():
    positives = [item for item in items if item["boxes"]]
    budget = min(len(positives), max(1, round(len(items) * 0.25))) if positives else 0
    source_rng = random.Random(f"{SEED}:{source}")
    negative_task_ids.update(item["task_id"] for item in source_rng.sample(positives, budget))

if OUTPUT.exists():
    for split in ("train", "validation", "test"):
        path = OUTPUT / split
        if path.exists():
            shutil.rmtree(path)
    for name in ("dataset.yaml", "metadata.json"):
        path = OUTPUT / name
        if path.exists():
            path.unlink()
for split in ("train", "validation", "test"):
    (OUTPUT / split / "images").mkdir(parents=True)
    (OUTPUT / split / "labels").mkdir(parents=True)

manifest = []
for record in records:
    split = assignment[record["source"]]
    suffix = record["source_path"].suffix.lower() or ".jpg"
    name = f"task_{record['task_id']}{suffix}"
    destination = OUTPUT / split / "images" / name
    try:
        os.link(record["source_path"], destination)
    except OSError:
        shutil.copy2(record["source_path"], destination)
    lines = ["0 " + " ".join(f"{value:.7f}" for value in box) for box in record["boxes"]]
    (OUTPUT / split / "labels" / f"task_{record['task_id']}.txt").write_text(
        "\n".join(lines) + ("\n" if lines else ""), encoding="utf-8"
    )
    manifest.append(
        {"task_id": record["task_id"], "source": record["source"], "split": split, "boxes": len(lines)}
    )
    if record["task_id"] in negative_task_ids:
        for index, (score, left, top, crop) in enumerate(background_candidates(record), start=1):
            negative_name = f"negative_task_{record['task_id']}_{index}.jpg"
            crop.save(OUTPUT / split / "images" / negative_name, quality=92)
            (OUTPUT / split / "labels" / f"negative_task_{record['task_id']}_{index}.txt").write_text("", encoding="utf-8")
            manifest.append(
                {
                    "task_id": f"negative_{record['task_id']}_{index}",
                    "source_task_id": record["task_id"],
                    "source": record["source"],
                    "split": split,
                    "boxes": 0,
                    "kind": "hard_background_crop",
                    "crop_origin": [left, top],
                    "selection_score": round(score, 4),
                }
            )

statistics = {}
for split in ("train", "validation", "test"):
    subset = [item for item in manifest if item["split"] == split]
    statistics[split] = {
        "images": len(subset),
        "boxes": sum(item["boxes"] for item in subset),
        "negative_images": sum(item["boxes"] == 0 for item in subset),
        "sources": len({item["source"] for item in subset}),
    }

(OUTPUT / "dataset.yaml").write_text(
    f"path: {OUTPUT}\ntrain: train/images\nval: validation/images\ntest: test/images\n\nnames:\n  0: maize_core\n",
    encoding="utf-8",
)
(OUTPUT / "metadata.json").write_text(
    json.dumps(
        {
            "source": "PlantCensus Label Studio project 3 confirmed annotations",
            "class": "maize_core",
            "split_policy": "all frames from the same source video stay in one split",
            "negative_policy": "only complete human-confirmed images with zero maize centres; no inferred crops",
            "uncertain_policy": "exclude complete images containing uncertain_cluster from training and evaluation",
            "excluded_uncertain_count": len(excluded_uncertain),
            "excluded_uncertain_task_ids": [record["task_id"] for record in excluded_uncertain],
            "seed": SEED,
            "statistics": statistics,
            "manifest": manifest,
        },
        indent=2,
    )
    + "\n",
    encoding="utf-8",
)
print(json.dumps(statistics, indent=2))
