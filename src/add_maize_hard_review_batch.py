#!/usr/bin/env python3
"""Add the prepared 20161228_152329 review batch without changing old tasks."""

from pathlib import Path

from django.core.files import File
from data_import.models import FileUpload
from projects.models import Project
from tasks.models import Task
from users.models import User


ROOT = Path("/home/alexander/Documents/Codex/plantvision")
BATCH = ROOT / "dataset/maize_field_labeling/pending_review_20161228_152329"
PROJECT_TITLE = "PlantCensus - Maíz de campo"
SESSION = "20161228_152329"

user = User.objects.order_by("id").first()
project = Project.objects.filter(title=PROJECT_TITLE).order_by("id").first()
if user is None or project is None:
    raise RuntimeError("Label Studio no está configurado con el proyecto de maíz")

existing = {
    Path(task.data.get("source", "")).name
    for task in Task.objects.filter(project=project).only("data")
    if task.data.get("source")
}

added = 0
for image in sorted((BATCH / "images").glob("*.jpg")):
    if image.name in existing:
        continue
    upload = FileUpload(user=user, project=project)
    with image.open("rb") as stream:
        upload.file.save(image.name, File(stream), save=True)
    stored_path = upload.file.name.removeprefix("upload/")
    Task.objects.create(
        project=project,
        file_upload=upload,
        data={
            "image": f"/data/upload/{stored_path}",
            "split": "pending_review",
            "session": SESSION,
            "source": image.name,
            "batch": "hard_case_review_20260825",
        },
        overlap=1,
    )
    added += 1

print({
    "project_id": project.id,
    "tasks_added": added,
    "batch_tasks": Task.objects.filter(
        project=project, data__session=SESSION, data__split="pending_review"
    ).count(),
    "tasks_total": Task.objects.filter(project=project).count(),
})
