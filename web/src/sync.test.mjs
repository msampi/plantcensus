import assert from "node:assert/strict";
import test from "node:test";

import { estimateConsensusShift, interpolateDetections, sampleDetections } from "./sync.js";

test("interpolates linearly between two real detections", () => {
  const d0 = { time: 1.0, width: 960, height: 540, points: [{ x: 100, y: 120 }] };
  const d1 = { time: 1.2, width: 960, height: 540, points: [{ x: 108, y: 180 }] };
  const mid = interpolateDetections(d0, d1, 1.1);
  assert.equal(mid.points.length, 1);
  assert.ok(Math.abs(mid.points[0].x - 104) < 1e-6);
  assert.ok(Math.abs(mid.points[0].y - 150) < 1e-6);
  assert.equal(mid.points[0].alpha, 1);
});

test("dense row moving more than half the spacing does not swap plants", () => {
  // Spacing between plants is 90px; camera moves 55px downward between analyses.
  // Naive nearest-neighbor would match B(190) to A'(155) upward (-35px).
  const d0 = {
    time: 0.0,
    width: 960,
    height: 540,
    points: [
      { x: 300, y: 100 },
      { x: 300, y: 190 },
      { x: 300, y: 280 },
      { x: 300, y: 370 },
    ],
  };
  const d1 = {
    time: 0.1,
    width: 960,
    height: 540,
    points: [
      { x: 300, y: 155 },
      { x: 300, y: 245 },
      { x: 300, y: 335 },
      { x: 300, y: 425 },
    ],
  };
  const shift = estimateConsensusShift(d0.points, d1.points, 960, 540);
  assert.ok(Math.abs(shift.dy - 55) < 1);

  const mid = interpolateDetections(d0, d1, 0.05);
  const ys = mid.points.map((p) => p.y).sort((a, b) => a - b);
  assert.deepEqual(
    ys.map((y) => Math.round(y)),
    [128, 218, 308, 398],
  );
});

test("sampleDetections picks exact bracketing frames from timeline", () => {
  const timeline = [
    { time: 0.0, width: 960, height: 540, points: [{ x: 100, y: 100 }] },
    { time: 0.1, width: 960, height: 540, points: [{ x: 100, y: 140 }] },
    { time: 0.2, width: 960, height: 540, points: [{ x: 100, y: 180 }] },
  ];
  const atExact = sampleDetections(timeline, 0.1);
  assert.equal(atExact.points[0].y, 140);

  const atThreeQuarters = sampleDetections(timeline, 0.175);
  assert.ok(Math.abs(atThreeQuarters.points[0].y - 170) < 1e-6);
});

test("newly entering plant fades in along consensus motion without jumping", () => {
  const d0 = {
    time: 0.0,
    width: 960,
    height: 540,
    points: [
      { x: 300, y: 200 },
      { x: 300, y: 300 },
    ],
  };
  const d1 = {
    time: 0.1,
    width: 960,
    height: 540,
    points: [
      { x: 300, y: 60 },
      { x: 300, y: 240 },
      { x: 300, y: 340 },
    ],
  };
  const mid = interpolateDetections(d0, d1, 0.05);
  const entering = mid.points.find((p) => p.y < 100);
  assert.ok(entering);
  assert.ok(Math.abs(entering.y - 40) < 1);
  assert.ok(Math.abs(entering.alpha - 0.5) < 1e-6);
});
