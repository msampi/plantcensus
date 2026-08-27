#!/usr/bin/env python3
"""Remove the known accidental, unannotated duplicate import from project 3."""

from data_import.models import FileUpload
from tasks.models import Prediction, Task


duplicates = Task.objects.filter(project_id=3, id__gt=346).order_by("id")
if duplicates.count() != 148:
    raise RuntimeError(f"Se esperaban exactamente 148 duplicados; encontrados: {duplicates.count()}")
if any(task.annotations.exists() or Prediction.objects.filter(task=task).exists() for task in duplicates):
    raise RuntimeError("La tanda duplicada contiene anotaciones o predicciones y no se eliminará")

upload_ids = list(duplicates.exclude(file_upload_id=None).values_list("file_upload_id", flat=True))
uploads = list(FileUpload.objects.filter(id__in=upload_ids))
duplicates.delete()
for upload in uploads:
    upload.file.delete(save=False)
    upload.delete()

print({"duplicate_tasks_removed": 148, "uploads_removed": len(uploads)})
