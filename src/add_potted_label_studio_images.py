import re
from pathlib import Path

from django.contrib.auth import get_user_model
from django.core.files import File

from data_import.models import FileUpload
from projects.models import Project
from tasks.models import Task


PROJECT_ID = 2
RAW_DIR = Path("/home/alexander/Documents/Codex/plantvision/dataset/raw")
IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".webp"}


project = Project.objects.get(pk=PROJECT_ID)
user = get_user_model().objects.first()


def original_name(stored_name: str) -> str:
    name = Path(stored_name).name
    return re.sub(r"^[0-9a-f]{8}-", "", name, count=1)


existing = {
    original_name(name)
    for name in FileUpload.objects.filter(project=project).values_list("file", flat=True)
}

added = []
for source in sorted(RAW_DIR.iterdir()):
    if not source.is_file() or source.suffix.lower() not in IMAGE_SUFFIXES:
        continue
    # Project 2 is the current potted-seedling photo series. Older
    # PlantVision_* files belong to the first experiment and stay separate.
    if not source.name.startswith("IMG_20260824_") or source.name in existing:
        continue

    upload = FileUpload(user=user, project=project)
    with source.open("rb") as stream:
        upload.file.save(source.name, File(stream), save=True)

    stored_path = upload.file.name.removeprefix("upload/")
    Task.objects.create(
        project=project,
        file_upload=upload,
        data={"image": f"/data/upload/{stored_path}"},
    )
    added.append(source.name)

print(f"ADDED={len(added)}")
print(f"TOTAL_TASKS={Task.objects.filter(project=project).count()}")
for name in added:
    print(f"NEW={name}")
