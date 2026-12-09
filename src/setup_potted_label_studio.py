#!/usr/bin/env python3
"""Create or update the manual potted-seedling labeling project.

Run this file from a Label Studio Django shell. Existing annotations are never
deleted. Tasks are added only when their image URL is not already present.
"""

from pathlib import Path

from projects.models import Project
from tasks.models import Task
from users.models import User


root = Path("/home/alexander/Documents/Codex/plantvision")
files = sorted((root / "dataset" / "raw").glob("IMG_20260824_*.jpg"))
user = User.objects.order_by("id").first()
if user is None:
    raise RuntimeError("Label Studio no tiene un usuario configurado")

label_config = """<View>
  <Header value="Marcá la maceta completa con su plantín"/>
  <Image name="image" value="$image" zoom="true"/>
  <RectangleLabels name="label" toName="image">
    <Label value="potted_seedling" background="#45A832"/>
  </RectangleLabels>
</View>"""

project, created = Project.objects.get_or_create(
    title="PlantCensus - Plantines en maceta",
    defaults={
        "description": "Dataset experimental de laboratorio. Una caja por maceta con plantín; incluir maceta y hojas.",
        "organization": user.active_organization,
        "created_by": user,
        "is_published": True,
        "show_skip_button": True,
        "enable_empty_annotation": True,
        "label_config": label_config,
    },
)
project.description = "Dataset experimental de laboratorio. Una caja por maceta con plantín; incluir maceta y hojas."
project.label_config = label_config
project.is_published = True
project.show_skip_button = True
project.enable_empty_annotation = True
project.save()

existing = {task.data.get("image") for task in Task.objects.filter(project=project).only("data")}
new_tasks = []
for path in files:
    url = f"/data/local-files/?d={path.name}"
    if url not in existing:
        new_tasks.append(Task(project=project, data={"image": url}, overlap=1))
Task.objects.bulk_create(new_tasks)

print({
    "project_id": project.id,
    "created": created,
    "images_found": len(files),
    "tasks_added": len(new_tasks),
    "tasks_total": Task.objects.filter(project=project).count(),
})
