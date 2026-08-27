#!/usr/bin/env python3
"""Move selected March 2017 videos to train while preserving video-level holdout."""

import json
import sqlite3
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"
MANIFEST = ROOT / "dataset" / "maize_field_labeling" / "manifest.json"
BACKUP = ROOT / "label-studio-data" / "migration_backups" / "maize_split_before_video_domain_v1.json"
PROJECT_ID = 3

TRAIN_SOURCES = {
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_170748.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_180925.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_181940.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_185736.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_190042.mp4",
}

TEST_SOURCES = {
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_171025.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/original_videos/20170304_191408.mp4",
    "dataset/field_sources/crop_rows/maize/session_20170304/reference_images/20170304_170728.jpg",
    "dataset/field_sources/crop_rows/maize/session_20170304/reference_images/20170304_174241.jpg",
}


def main():
    if TRAIN_SOURCES & TEST_SOURCES:
        raise RuntimeError("Una fuente aparece simultáneamente en entrenamiento y prueba")

    connection = sqlite3.connect(DB)
    rows = connection.execute(
        "select id, data from task where project_id=? order by id", (PROJECT_ID,)
    ).fetchall()
    before = []
    changed = 0
    seen = set()
    for task_id, data_json in rows:
        data = json.loads(data_json)
        source = data.get("source")
        if source not in TRAIN_SOURCES | TEST_SOURCES:
            continue
        seen.add(source)
        before.append({"task_id": task_id, "source": source, "split": data.get("split")})
        desired = "train" if source in TRAIN_SOURCES else "test"
        if data.get("split") != desired:
            data["split"] = desired
            connection.execute("update task set data=? where id=?", (json.dumps(data), task_id))
            changed += 1
    missing = (TRAIN_SOURCES | TEST_SOURCES) - seen
    if missing:
        connection.rollback()
        raise RuntimeError(f"No se encontraron estas fuentes: {sorted(missing)}")
    BACKUP.parent.mkdir(parents=True, exist_ok=True)
    if not BACKUP.exists():
        BACKUP.write_text(json.dumps(before, indent=2) + "\n", encoding="utf-8")
    connection.commit()
    connection.close()

    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    manifest_changed = 0
    for item in manifest["images"]:
        source = item.get("source")
        if source in TRAIN_SOURCES | TEST_SOURCES:
            desired = "train" if source in TRAIN_SOURCES else "test"
            if item.get("split") != desired:
                item["split"] = desired
                manifest_changed += 1
    manifest["counts"] = {
        split: sum(item["split"] == split for item in manifest["images"])
        for split in ("train", "validation", "test")
    }
    manifest["splitPolicy"] = (
        "Domain-aware split by complete source video; selected March 2017 videos train, "
        "different complete March 2017 videos remain test."
    )
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(json.dumps({
        "tasks_changed": changed,
        "manifest_items_changed": manifest_changed,
        "march2017_train_sources": len(TRAIN_SOURCES),
        "march2017_test_sources": len(TEST_SOURCES),
        "counts": manifest["counts"],
        "backup": str(BACKUP),
    }, indent=2))


if __name__ == "__main__":
    main()
