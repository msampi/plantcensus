#!/usr/bin/env python3
"""Promote the fully reviewed 20161228 session to train as one source group."""

import json
import sqlite3
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
BATCH = ROOT / "dataset/maize_field_labeling/pending_review_20161228_152329"
MANIFEST = BATCH / "manifest.json"
BACKUP = ROOT / "label-studio-data/migration_backups/before_promote_20161228_152329.json"
SOURCE_BACKUP = ROOT / "label-studio-data/migration_backups/before_promote_complete_source_20161228_152329.json"
PROJECT_ID = 3
SESSION = "20161228_152329"
SOURCE = "dataset/field_sources/crop_rows/maize/session_20161228/original_videos/20161228_152329.mp4"


connection = sqlite3.connect(DB)
rows = connection.execute(
    "select id, data from task where project_id=? and json_extract(data, '$.session')=? order by id",
    (PROJECT_ID, SESSION),
).fetchall()
if len(rows) != 20:
    raise RuntimeError(f"Se esperaban 20 tareas de la sesión; se encontraron {len(rows)}")

confirmed = connection.execute(
    """
    select count(*) from task t
    where t.project_id=? and json_extract(t.data, '$.session')=?
      and exists(select 1 from task_completion a where a.task_id=t.id and a.was_cancelled=0)
    """,
    (PROJECT_ID, SESSION),
).fetchone()[0]
if confirmed != len(rows):
    raise RuntimeError(f"La sesión no está completamente confirmada: {confirmed}/{len(rows)}")

before = [{"task_id": task_id, "data": json.loads(data)} for task_id, data in rows]
BACKUP.parent.mkdir(parents=True, exist_ok=True)
if not BACKUP.exists():
    BACKUP.write_text(json.dumps(before, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

for task_id, data_json in rows:
    data = json.loads(data_json)
    data["source"] = SOURCE
    data["split"] = "train"
    data["review_status"] = "human_confirmed"
    connection.execute("update task set data=? where id=?", (json.dumps(data), task_id))
connection.commit()

# Older reviewed frames from this same video were previously validation data.
# Once the new hard batch becomes training data, every frame from the complete
# source must move with it to prevent temporal leakage.
source_rows = connection.execute(
    "select id, data from task where project_id=? and json_extract(data, '$.source')=? order by id",
    (PROJECT_ID, SOURCE),
).fetchall()
if not SOURCE_BACKUP.exists():
    SOURCE_BACKUP.write_text(
        json.dumps(
            [{"task_id": task_id, "data": json.loads(data)} for task_id, data in source_rows],
            ensure_ascii=False,
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
for task_id, data_json in source_rows:
    data = json.loads(data_json)
    data["split"] = "train"
    connection.execute("update task set data=? where id=?", (json.dumps(data), task_id))
connection.commit()
connection.close()

manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
manifest["status"] = "human_confirmed_promoted_to_train"
manifest["intended_role"] = "hard_case_training"
manifest["training_allowed"] = True
manifest["assigned_split"] = "train"
manifest["source"]["dataset_source_id"] = SOURCE
manifest["notes"] = (
    "The complete reviewed session is assigned to train. It must not be used for validation or test."
)
MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

print(json.dumps({
    "tasks_promoted": len(rows),
    "complete_source_tasks_in_train": len(source_rows),
    "confirmed": confirmed,
    "split": "train",
    "source": SOURCE,
    "backup": str(BACKUP),
}, ensure_ascii=False, indent=2))
