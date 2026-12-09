import assert from "node:assert/strict";
import test from "node:test";

import {
  createTrackTimeline,
  estimateConsensusShift,
  pushDetection,
  sampleTimeline,
} from "./sync.js";

test("confirmed track interpolates smoothly between two detections", () => {
  const tl = createTrackTimeline(0);
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 100, y: 120, score: 0.6 }] });
  pushDetection(tl, { time: 0.2, width: 960, height: 540, points: [{ x: 108, y: 180, score: 0.6 }] });
  const mid = sampleTimeline(tl, 0.1);
  assert.equal(mid.points.length, 1);
  assert.ok(Math.abs(mid.points[0].x - 104) < 0.01);
  assert.ok(Math.abs(mid.points[0].y - 150) < 0.01);
  assert.equal(mid.points[0].alpha, 1);
});

test("bridges missed analyses without flickering when the plant reappears", () => {
  const tl = createTrackTimeline(0);
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 300, y: 100, score: 0.5 }] });
  pushDetection(tl, { time: 0.05, width: 960, height: 540, points: [{ x: 300, y: 130, score: 0.5 }] });
  // Model misses the plant completely for two frames
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [] });
  pushDetection(tl, { time: 0.15, width: 960, height: 540, points: [] });
  // Plant reappears
  pushDetection(tl, { time: 0.2, width: 960, height: 540, points: [{ x: 300, y: 220, score: 0.5 }] });

  // Sampling right in the middle of the gap must stay at full opacity and on the true path!
  const duringGap = sampleTimeline(tl, 0.125);
  assert.equal(duringGap.points.length, 1);
  assert.equal(duringGap.points[0].alpha, 1);
  assert.ok(Math.abs(duringGap.points[0].y - 175) < 1);
});

test("keeps a confirmed track alive on low-confidence peaks (0.10..0.20)", () => {
  const tl = createTrackTimeline(0);
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 200, y: 100, score: 0.3 }] });
  pushDetection(tl, { time: 0.05, width: 960, height: 540, points: [{ x: 200, y: 120, score: 0.3 }] });
  // Score dips to 0.14 (below 0.20 threshold, above 0.10 keep threshold)
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [{ x: 200, y: 140, score: 0.14 }] });

  const sampled = sampleTimeline(tl, 0.1);
  assert.equal(sampled.points.length, 1);
  assert.equal(sampled.points[0].alpha, 1);
  assert.ok(Math.abs(sampled.points[0].y - 140) < 1);
});

test("suppresses single-frame weak noise flashes", () => {
  const tl = createTrackTimeline(0);
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [] });
  // Weak 1-frame false positive on dirt (0.24 < STRONG_CONFIDENCE)
  pushDetection(tl, { time: 0.05, width: 960, height: 540, points: [{ x: 400, y: 250, score: 0.24 }] });
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [] });

  const atFlash = sampleTimeline(tl, 0.05);
  assert.equal(atFlash.points.length, 0);
});

test("dense row moving more than half the spacing does not swap plants", () => {
  const d0 = [
    { x: 300, y: 100, score: 0.6 },
    { x: 300, y: 190, score: 0.6 },
    { x: 300, y: 280, score: 0.6 },
    { x: 300, y: 370, score: 0.6 },
  ];
  const d1 = [
    { x: 300, y: 155, score: 0.6 },
    { x: 300, y: 245, score: 0.6 },
    { x: 300, y: 335, score: 0.6 },
    { x: 300, y: 425, score: 0.6 },
  ];
  const shift = estimateConsensusShift(d0, d1, 960, 540);
  assert.ok(Math.abs(shift.dy - 55) < 1);

  const tl = createTrackTimeline(0);
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: d0 });
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: d1 });
  const mid = sampleTimeline(tl, 0.05);
  const ys = mid.points.map((p) => Math.round(p.y)).sort((a, b) => a - b);
  assert.deepEqual(ys, [128, 218, 308, 398]);
});
