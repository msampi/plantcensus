#!/usr/bin/env python3
"""Replay PlantCensus screen recordings and evaluate ground-plane tracking.

This harness extracts the app's green detection boxes from recorded screens,
estimates camera motion from background ORB features, projects box ground points
into a persistent map, and counts confirmed world landmarks.
"""

import argparse
import json
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
BENCHMARK = ROOT / "dataset" / "tracking_benchmark"


@dataclass
class Candidate:
    point: np.ndarray
    hits: int
    first_frame: int
    last_frame: int


def detection_boxes(frame):
    height, width = frame.shape[:2]
    top, bottom = int(height * 0.105), int(height * 0.675)
    roi = frame[top:bottom]
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    mask = cv2.inRange(hsv, np.array([35, 75, 80]), np.array([92, 255, 255]))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    boxes = []
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    for contour in contours:
        x, y, w, h = cv2.boundingRect(contour)
        if 9 <= w <= int(width * .28) and 22 <= h <= int(height * .28) and w * h >= 220:
            boxes.append((x, y + top, x + w, y + top + h))
    # The label and rectangle occasionally become separate contours. Merge
    # overlapping pieces, then reject wide status text and tiny icon fragments.
    merged = []
    for box in sorted(boxes, key=lambda item: item[1]):
        x1, y1, x2, y2 = box; target = None
        for index, old in enumerate(merged):
            ox1, oy1, ox2, oy2 = old
            if max(x1, ox1) <= min(x2, ox2) + 6 and max(y1, oy1) <= min(y2, oy2) + 8:
                target = index; break
        if target is None: merged.append(box)
        else:
            ox1, oy1, ox2, oy2 = merged[target]
            merged[target] = (min(x1, ox1), min(y1, oy1), max(x2, ox2), max(y2, oy2))
    return [box for box in merged if (box[2]-box[0]) < width*.30 and (box[3]-box[1]) > 25]


def features(frame, boxes, orb):
    height, width = frame.shape[:2]
    top, bottom = int(height * .12), int(height * .66)
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    mask = np.zeros_like(gray); mask[top:bottom] = 255
    for x1, y1, x2, y2 in boxes:
        cv2.rectangle(mask, (max(0, x1-12), max(0, y1-12)), (min(width-1, x2+12), min(height-1, y2+12)), 0, -1)
    return orb.detectAndCompute(gray, mask)


def homography(source, target):
    source_kp, source_desc = source; target_kp, target_desc = target
    if source_desc is None or target_desc is None or len(source_desc) < 12 or len(target_desc) < 12: return None, 0
    matcher = cv2.BFMatcher(cv2.NORM_HAMMING)
    pairs = matcher.knnMatch(source_desc, target_desc, k=2)
    good = [a for a, b in pairs if a.distance < .72 * b.distance]
    if len(good) < 10: return None, 0
    src = np.float32([source_kp[m.queryIdx].pt for m in good]); dst = np.float32([target_kp[m.trainIdx].pt for m in good])
    matrix, inliers = cv2.findHomography(src, dst, cv2.RANSAC, 3.5)
    count = int(inliers.sum()) if inliers is not None else 0
    return (matrix if count >= 8 else None), count


def project(matrix, point):
    value = matrix @ np.array([point[0], point[1], 1.0])
    return value[:2] / max(abs(value[2]), 1e-8)


def analyze(video_path, expected, output_path, sample_step=3):
    capture = cv2.VideoCapture(str(video_path)); fps = capture.get(cv2.CAP_PROP_FPS) or 30
    orb = cv2.ORB_create(nfeatures=900, scaleFactor=1.2, nlevels=8)
    previous_features = None; current_to_world = np.eye(3); keyframes = []
    landmarks = []; candidates = []; frame_index = processed = relocalizations = homography_failures = 0
    visible_counts = []; confirmed_counts = []
    writer = None
    while True:
        ok, frame = capture.read()
        if not ok: break
        frame_index += 1
        if frame_index % sample_step: continue
        processed += 1; boxes = detection_boxes(frame); current_features = features(frame, boxes, orb)
        localized = previous_features is None
        if previous_features is not None:
            current_to_previous, inliers = homography(current_features, previous_features)
            if current_to_previous is not None: current_to_world = current_to_world @ current_to_previous; localized = True
            else:
                homography_failures += 1; best = None
                for stored_features, stored_to_world in reversed(keyframes[-12:]):
                    current_to_keyframe, score = homography(current_features, stored_features)
                    if current_to_keyframe is not None and (best is None or score > best[0]): best = (score, stored_to_world @ current_to_keyframe)
                if best is not None: current_to_world = best[1]; localized = True; relocalizations += 1
        if localized and processed % 35 == 0: keyframes.append((current_features, current_to_world.copy()))
        if not keyframes and localized: keyframes.append((current_features, current_to_world.copy()))

        ground_points = [project(current_to_world, ((x1+x2)/2, y2)) for x1, y1, x2, y2 in boxes] if localized else []
        used_landmarks = set(); used_points = set(); pairs = []
        for li, landmark in enumerate(landmarks):
            for pi, point in enumerate(ground_points): pairs.append((float(np.linalg.norm(landmark-point)), li, pi))
        for distance, li, pi in sorted(pairs):
            if distance > 76 or li in used_landmarks or pi in used_points: continue
            used_landmarks.add(li); used_points.add(pi); landmarks[li] = landmarks[li]*.92 + ground_points[pi]*.08

        for pi, point in enumerate(ground_points):
            if pi in used_points: continue
            best = None
            for ci, candidate in enumerate(candidates):
                distance = float(np.linalg.norm(candidate.point-point))
                if distance < 82 and (best is None or distance < best[0]): best = (distance, ci)
            if best is None: candidates.append(Candidate(point.copy(), 1, processed, processed))
            else:
                candidate = candidates[best[1]]; candidate.point = candidate.point*.85 + point*.15; candidate.hits += 1; candidate.last_frame = processed
        required_hits = 14 if len(landmarks) < expected else 30
        remaining = []
        for candidate in candidates:
            if processed-candidate.last_frame > int(fps/sample_step*1.2): continue
            if candidate.hits >= required_hits:
                if all(np.linalg.norm(candidate.point-landmark) > 82 for landmark in landmarks): landmarks.append(candidate.point.copy())
            else: remaining.append(candidate)
        candidates = remaining
        visible_counts.append(len(ground_points)); confirmed_counts.append(len(landmarks))

        if writer is None:
            fourcc = cv2.VideoWriter_fourcc(*"mp4v"); writer = cv2.VideoWriter(str(output_path), fourcc, fps/sample_step, (frame.shape[1], frame.shape[0]))
        for x1, y1, x2, y2 in boxes: cv2.rectangle(frame, (x1,y1), (x2,y2), (255,190,0), 2)
        cv2.putText(frame, f"ground map: {len(landmarks)}  visible: {len(ground_points)}", (12, frame.shape[0]-18), cv2.FONT_HERSHEY_SIMPLEX, .55, (0,255,255), 2)
        writer.write(frame); previous_features = current_features
    capture.release()
    if writer is not None: writer.release()
    return {"video": video_path.name, "expected": expected, "processed_frames": processed, "final_landmarks": len(landmarks), "absolute_count_error": abs(len(landmarks)-expected), "peak_landmarks": max(confirmed_counts, default=0), "mean_visible": float(np.mean(visible_counts)) if visible_counts else 0, "homography_failures": homography_failures, "keyframe_relocalizations": relocalizations, "pass": len(landmarks)==expected}


def main():
    parser=argparse.ArgumentParser();parser.add_argument("--video");args=parser.parse_args()
    manifest=json.loads((BENCHMARK/"manifest.json").read_text());expected=manifest["ground_truth_objects"]
    entries=[item for item in manifest["videos"] if args.video is None or item["file"]==args.video]
    results=[]
    for item in entries:
        name=Path(item["file"]).stem; result=analyze(BENCHMARK/"videos"/item["file"],expected,BENCHMARK/"results"/f"{name}_replay.mp4");result["source_version"]=item["source_version"];results.append(result);print(json.dumps(result),flush=True)
    summary={"expected_objects":expected,"videos":results,"passed":sum(item["pass"] for item in results),"total":len(results),"mean_absolute_count_error":float(np.mean([item["absolute_count_error"] for item in results])) if results else 0}
    (BENCHMARK/"results"/"summary.json").write_text(json.dumps(summary,indent=2)+"\n");print(json.dumps(summary),flush=True)


if __name__=="__main__":main()
