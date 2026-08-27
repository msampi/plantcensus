#!/usr/bin/env python3
"""Evaluate stored plant-center predictions against confirmed Label Studio points."""

import argparse
import json
import math
import sqlite3
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / "label-studio-data" / "label_studio.sqlite3"


def points(results):
    output = []
    for result in json.loads(results):
        value = result.get("value", {})
        if result.get("type") == "keypointlabels" and value.get("keypointlabels") == ["maize_center"]:
            output.append((float(value["x"]), float(value["y"])))
    return output


def score(predicted, truth, tolerance):
    matched = set()
    tp = 0
    for px, py in predicted:
        candidates = [
            (math.hypot(px - tx, py - ty), index)
            for index, (tx, ty) in enumerate(truth)
            if index not in matched
        ]
        distance, index = min(candidates, default=(float("inf"), -1))
        if distance <= tolerance:
            matched.add(index)
            tp += 1
    return tp, len(predicted) - tp, len(truth) - tp


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--first-task", type=int, default=551)
    parser.add_argument("--last-task", type=int, default=570)
    parser.add_argument("--model-version", default="maize_center_heatmap_v4_holdout_points")
    parser.add_argument("--tolerance", type=float, default=3.0, help="Distance in image percentage points")
    args = parser.parse_args()

    connection = sqlite3.connect(DB)
    rows = connection.execute(
        """
        select t.id, a.result, p.result
        from task t
        join task_completion a on a.task_id=t.id and a.was_cancelled=0
        join prediction p on p.task_id=t.id and p.model_version=?
        where t.project_id=3 and t.id between ? and ?
        order by t.id
        """,
        (args.model_version, args.first_task, args.last_task),
    ).fetchall()
    connection.close()

    totals = [0, 0, 0]
    details = []
    for task_id, truth_json, prediction_json in rows:
        truth = points(truth_json)
        predicted = points(prediction_json)
        task_score = score(predicted, truth, args.tolerance)
        totals = [left + right for left, right in zip(totals, task_score)]
        details.append({"task": task_id, "human": len(truth), "predicted": len(predicted), "tp": task_score[0]})

    tp, fp, fn = totals
    precision = tp / max(tp + fp, 1)
    recall = tp / max(tp + fn, 1)
    summary = {
        "model_version": args.model_version,
        "tasks": len(rows),
        "tolerance_percent": args.tolerance,
        "precision": precision,
        "recall": recall,
        "f1": 2 * precision * recall / max(precision + recall, 1e-9),
        "tp": tp,
        "fp": fp,
        "fn": fn,
        "details": details,
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
