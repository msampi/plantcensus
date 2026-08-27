"""Add selected clean diagnostic frames to Label Studio project 2.

Run with: label-studio shell src/add_diagnostic_retraining_to_label_studio.py
Existing tasks and annotations are preserved.
"""

import re
from pathlib import Path

from django.contrib.auth import get_user_model
from django.core.files import File

from data_import.models import FileUpload
from projects.models import Project
from tasks.models import Task


ROOT = Path("/home/alexander/Documents/Codex/plantvision")
SOURCE = ROOT / "dataset" / "diagnostic_retraining" / "sequence_20260824_2044"
PROJECT_ID = 2


def original_name(stored_name: str) -> str:
    return re.sub(r"^[0-9a-f]{8}-", "", Path(stored_name).name, count=1)


project = Project.objects.get(pk=PROJECT_ID)
user = get_user_model().objects.first()
existing = {
    original_name(name)
    for name in FileUpload.objects.filter(project=project).values_list("file", flat=True)
}

added = []
for source in sorted(SOURCE.glob("DIAG_RETRAIN_*.jpg")):
    if source.name in existing:
        continue
    upload = FileUpload(user=user, project=project)
    with source.open("rb") as stream:
        upload.file.save(source.name, File(stream), save=True)
    stored_path = upload.file.name.removeprefix("upload/")
    Task.objects.create(
        project=project,
        file_upload=upload,
        data={"image": f"/data/upload/{stored_path}", "source": "diagnostic_retraining"},
    )
    added.append(source.name)

print({
    "project_id": PROJECT_ID,
    "source_images": len(list(SOURCE.glob("DIAG_RETRAIN_*.jpg"))),
    "tasks_added": len(added),
    "tasks_total": Task.objects.filter(project=project).count(),
})
