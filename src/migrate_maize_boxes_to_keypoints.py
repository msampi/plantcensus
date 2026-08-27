#!/usr/bin/env python3
"""Convert project-3 maize rectangles to editable plant-center keypoints."""

import json
from datetime import datetime
from pathlib import Path

from projects.models import Project
from tasks.models import Annotation, AnnotationDraft, Prediction


ROOT = Path("/home/alexander/Documents/Codex/plantvision")
PROJECT_ID = 3
BACKUP = ROOT / "label-studio-data" / "migration_backups"


def convert(results):
    converted = []
    for result in results:
        value = result.get("value", {})
        labels = value.get("rectanglelabels", [])
        if result.get("type") == "rectanglelabels" and labels == ["maize_seedling"]:
            item = dict(result)
            item["from_name"] = "plant_center"
            item["type"] = "keypointlabels"
            item["value"] = {
                "x": value["x"] + value["width"] / 2,
                "y": value["y"] + value["height"] / 2,
                "width": 0.8,
                "keypointlabels": ["maize_center"],
            }
            converted.append(item)
        elif result.get("type") == "rectanglelabels" and labels == ["uncertain_cluster"]:
            item = dict(result)
            item["from_name"] = "cluster"
            converted.append(item)
        else:
            converted.append(result)
    return converted


project = Project.objects.get(pk=PROJECT_ID)
collections = (
    ("annotations", Annotation.objects.filter(project=project)),
    ("drafts", AnnotationDraft.objects.filter(task__project=project)),
    ("predictions", Prediction.objects.filter(project=project)),
)
snapshot = {"project_id": PROJECT_ID, "created_at": datetime.now().isoformat(), "records": {}}
updated = {}
loaded = {}

for name, queryset in collections:
    snapshot["records"][name] = []
    loaded[name] = list(queryset)
    for record in loaded[name]:
        snapshot["records"][name].append({"id": record.id, "result": record.result})

BACKUP.mkdir(parents=True, exist_ok=True)
destination = BACKUP / f"before_keypoints_{datetime.now().strftime('%Y%m%d_%H%M%S')}.json"
destination.write_text(json.dumps(snapshot, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

for name, records in loaded.items():
    count = 0
    for record in records:
        changed = convert(record.result)
        if changed != record.result:
            # Some Label Studio rows are historical/soft-deleted and their
            # model save hook rejects them. A scoped queryset update safely
            # skips rows that disappeared while keeping live rows editable.
            count += type(record).objects.filter(pk=record.pk).update(result=changed)
    updated[name] = count

project.label_config = """<View>
  <Header value="Hacé un clic en el núcleo de cada planta de maíz visible"/>
  <Header value="El punto debe ir donde nacen las hojas; usá uncertain_cluster solo si no podés separar varias plantas." size="4"/>
  <Image name="image" value="$image" zoom="true"/>
  <KeyPointLabels name="plant_center" toName="image" pointSize="large" opacity="0.95">
    <Label value="maize_center" background="#1687FF"/>
  </KeyPointLabels>
  <RectangleLabels name="cluster" toName="image">
    <Label value="uncertain_cluster" background="#F2B134"/>
  </RectangleLabels>
</View>"""
project.save(update_fields=["label_config", "updated_at"])

print({"project_id": PROJECT_ID, "updated": updated, "backup": str(destination)})
