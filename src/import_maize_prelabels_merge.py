#!/usr/bin/env python3
"""Import maize-center proposals while preserving a user's saved draft points."""

import json
import math
import os
from pathlib import Path

from projects.models import Project
from tasks.models import Annotation, AnnotationDraft, Prediction, Task
from users.models import User


ROOT = Path("/home/alexander/Documents/Codex/plantvision")
PROJECT_ID = 3
SOURCE = Path(os.environ.get(
    "MAIZE_PRELABEL_SOURCE",
    ROOT / "dataset" / "maize_field_labeling" / "model_prelabels.json",
))
MERGE_DISTANCE_PERCENT = 2.5


def center(result):
    value = result.get("value", {})
    return float(value.get("x", 0)), float(value.get("y", 0))


def merge_results(saved, proposed):
    """Keep every saved region and add only non-overlapping proposals."""
    merged = list(saved)
    saved_centers = [center(item) for item in saved if item.get("type") == "keypointlabels"]
    for item in proposed:
        if item.get("type") != "keypointlabels":
            merged.append(item)
            continue
        x, y = center(item)
        if all(math.hypot(x - sx, y - sy) >= MERGE_DISTANCE_PERCENT for sx, sy in saved_centers):
            merged.append(item)
            saved_centers.append((x, y))
    return merged


project = Project.objects.get(pk=PROJECT_ID)
payload = json.loads(SOURCE.read_text(encoding="utf-8"))
user = User.objects.order_by("id").first()
summary = []

for item in payload:
    task = Task.objects.get(pk=item["task"], project=project)
    if Annotation.objects.filter(task=task, was_cancelled=False).exists():
        summary.append({"task": task.id, "status": "confirmed_untouched"})
        continue

    Prediction.objects.update_or_create(
        task=task,
        project=project,
        model_version=item["model_version"],
        defaults={"result": item["result"], "score": item["score"]},
    )

    draft, _ = AnnotationDraft.objects.get_or_create(
        task=task,
        user=user,
        annotation=None,
        defaults={"result": [], "was_postponed": False},
    )
    saved = draft.result or []
    merged = merge_results(saved, item["result"])
    draft.result = merged
    draft.was_postponed = False
    draft.save(update_fields=["result", "was_postponed", "updated_at"])
    summary.append({
        "task": task.id,
        "saved": len(saved),
        "proposed": len(item["result"]),
        "editable_total": len(merged),
    })

print(json.dumps(summary, ensure_ascii=False))
