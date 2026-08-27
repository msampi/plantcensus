#!/usr/bin/env python3
"""Import generated maize proposals as editable Label Studio predictions."""

import json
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

project = Project.objects.get(pk=PROJECT_ID)
payload = json.loads(SOURCE.read_text(encoding="utf-8"))
updated = 0
drafts_created = 0
user = User.objects.order_by("id").first()
for item in payload:
    task = Task.objects.get(pk=item["task"], project=project)
    # A task must expose a single current proposal set. Confirmed human
    # annotations are not part of the generated payload and remain untouched.
    Prediction.objects.filter(task=task, project=project).exclude(
        model_version=item["model_version"]
    ).delete()
    Prediction.objects.update_or_create(
        task=task,
        project=project,
        model_version=item["model_version"],
        defaults={"result": item["result"], "score": item["score"]},
    )
    updated += 1
    # New batches must open directly as editable work. Never create or replace
    # a draft after the human has submitted an annotation.
    if user and not Annotation.objects.filter(task=task).exists():
        AnnotationDraft.objects.update_or_create(
            task=task,
            user=user,
            annotation=None,
            defaults={"result": item["result"], "was_postponed": False},
        )
        drafts_created += 1

print({"project_id": PROJECT_ID, "predictions_updated": updated, "editable_drafts": drafts_created})
