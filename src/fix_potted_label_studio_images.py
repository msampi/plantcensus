from pathlib import Path

from django.contrib.auth import get_user_model
from django.core.files import File

from data_import.models import FileUpload
from projects.models import Project
from tasks.models import Task


PROJECT_ID = 2
RAW_DIR = Path("/home/alexander/Documents/Codex/plantvision/dataset/raw")


project = Project.objects.get(pk=PROJECT_ID)
user = get_user_model().objects.first()

updated = 0
for task in Task.objects.filter(project=project).order_by("id"):
    upload = task.file_upload
    if upload is None:
        filename = Path(task.data["image"].split("d=")[-1]).name
        source = RAW_DIR / filename
        if not source.is_file():
            print(f"MISSING {source}")
            continue
        upload = FileUpload(user=user, project=project)
        with source.open("rb") as stream:
            upload.file.save(filename, File(stream), save=True)

    task.file_upload = upload
    stored_path = upload.file.name.removeprefix("upload/")
    task.data = {"image": f"/data/upload/{stored_path}"}
    task.save(update_fields=["file_upload", "data", "updated_at"])
    updated += 1

print(f"UPDATED={updated}")
print("SAMPLE=", Task.objects.filter(project=project).values("id", "data", "file_upload_id").first())
