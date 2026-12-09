#!/usr/bin/env python3
"""Create or update the maize field labeling project without deleting annotations."""

import json
import re
from pathlib import Path

from django.core.files import File
from data_import.models import FileUpload
from projects.models import Project
from tasks.models import Task
from users.models import User


root = Path("/home/alexander/Documents/Codex/plantvision")
dataset = root / "dataset" / "maize_field_labeling"
served_prefix = "maize_field_labeling"
manifest = json.loads((dataset / "manifest.json").read_text(encoding="utf-8"))
user = User.objects.order_by("id").first()
if user is None:
    raise RuntimeError("Label Studio no tiene un usuario configurado")

label_config = """<View>
  <Header value="Hacé un clic en el núcleo de cada planta de maíz visible"/>
  <Header value="El punto debe ir donde nacen las hojas. Si deja de marcar, presioná 1 para reactivar maize_center." size="4"/>
  <Image name="image" value="$image" zoom="true"/>
  <KeyPointLabels name="plant_center" toName="image" pointSize="large" opacity="0.95" maxUsages="500">
    <Label value="maize_center" background="#1687FF" selected="true" hotkey="1" maxUsages="500"/>
  </KeyPointLabels>
  <RectangleLabels name="cluster" toName="image">
    <Label value="uncertain_cluster" background="#F2B134"/>
  </RectangleLabels>
</View>"""

project, created = Project.objects.get_or_create(
    title="PlantCensus - Maíz de campo",
    defaults={
        "description": "Plantas de maíz en recorridos de campo; divisiones preservadas por sesión.",
        "organization": user.active_organization,
        "created_by": user,
        "is_published": True,
        "show_skip_button": True,
        "enable_empty_annotation": True,
        "label_config": label_config,
    },
)
project.description = "Plantas de maíz en recorridos de campo; divisiones preservadas por sesión."
project.label_config = label_config
project.is_published = True
project.show_skip_button = True
project.enable_empty_annotation = True
project.save()

for task in Task.objects.filter(project=project).only("id", "data"):
    old_url = task.data.get("image", "")
    if old_url.startswith("/data/local-files/?d=images/"):
        task.data["image"] = old_url.replace("?d=images/", f"?d={served_prefix}/", 1)
        task.save(update_fields=["data"])

def original_name(stored_name):
    return re.sub(r"^[0-9a-f]{8}-", "", Path(stored_name).name, count=1)


existing_files = {
    original_name(name)
    for name in FileUpload.objects.filter(project=project).values_list("file", flat=True)
}
new_tasks = []
for item in manifest["images"]:
    relative_image = item["image"].removeprefix("images/")
    url = f"/data/local-files/?d={served_prefix}/{relative_image}"
    if Path(relative_image).name not in existing_files:
        new_tasks.append(
            Task(
                project=project,
                data={"image": url, "split": item["split"], "session": item["session"], "source": item["source"]},
                overlap=1,
            )
        )
Task.objects.bulk_create(new_tasks)

# Store the labeling copies through Label Studio's own upload storage. This is
# more reliable than local-file URLs and keeps the original field bank untouched.
for task in Task.objects.filter(project=project, file_upload__isnull=True).order_by("id"):
    relative = task.data["image"].split("?d=", 1)[-1].removeprefix(f"{served_prefix}/")
    source = dataset / "images" / relative
    if not source.is_file():
        raise RuntimeError(f"No se encontró la imagen preparada: {source}")
    upload = FileUpload(user=user, project=project)
    with source.open("rb") as stream:
        upload.file.save(source.name, File(stream), save=True)
    stored_path = upload.file.name.removeprefix("upload/")
    task.file_upload = upload
    task.data["image"] = f"/data/upload/{stored_path}"
    task.save(update_fields=["file_upload", "data", "updated_at"])

print(
    {
        "project_id": project.id,
        "created": created,
        "tasks_added": len(new_tasks),
        "tasks_total": Task.objects.filter(project=project).count(),
    }
)
