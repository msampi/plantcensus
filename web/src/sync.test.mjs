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

test("time-centered smoothing preserves constant velocity with zero lag", () => {
  const tl = createTrackTimeline(0);
  // Uneven timestamps, exact constant velocity vx=100, vy=300
  const times = [0.0, 0.04, 0.1, 0.15, 0.21];
  for (const t of times) {
    pushDetection(tl, {
      time: t,
      width: 960,
      height: 540,
      points: [{ x: 200 + 100 * t, y: 100 + 300 * t, score: 0.7 }],
    });
  }
  const sampled = sampleTimeline(tl, 0.12);
  assert.equal(sampled.points.length, 1);
  assert.ok(Math.abs(sampled.points[0].x - 212) < 1e-4);
  assert.ok(Math.abs(sampled.points[0].y - 136) < 1e-4);
});

test("time-centered smoothing damps small lateral jitter between analyses", () => {
  const tl = createTrackTimeline(0);
  // Alternating +-6px horizontal jitter around x=300 while moving smoothly down
  const frames = [
    { t: 0.0, x: 306, y: 100 },
    { t: 0.05, x: 294, y: 120 },
    { t: 0.1, x: 306, y: 140 },
    { t: 0.15, x: 294, y: 160 },
    { t: 0.2, x: 306, y: 180 },
  ];
  for (const frame of frames) {
    pushDetection(tl, {
      time: frame.t,
      width: 960,
      height: 540,
      points: [{ x: frame.x, y: frame.y, score: 0.7 }],
    });
  }
  const atMid = sampleTimeline(tl, 0.1);
  // Raw sample was at x=306 (6px off); smoothed value must be much closer to 300
  assert.ok(Math.abs(atMid.points[0].x - 300) < 2.5);
  assert.ok(Math.abs(atMid.points[0].y - 140) < 0.5);
});

test("counts a confirmed track once when crossing lineY and marks it counted", () => {
  const tl = createTrackTimeline(0);
  const lineY = 250;
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 300, y: 180, score: 0.7 }] });
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [{ x: 300, y: 230, score: 0.7 }] });
  pushDetection(tl, { time: 0.2, width: 960, height: 540, points: [{ x: 300, y: 280, score: 0.7 }] });
  pushDetection(tl, { time: 0.3, width: 960, height: 540, points: [{ x: 300, y: 330, score: 0.7 }] });

  const before = sampleTimeline(tl, 0.1, { lineY });
  assert.equal(before.newCrossings, 0);
  assert.equal(before.points[0].counted, false);

  const after = sampleTimeline(tl, 0.2, { lineY });
  assert.equal(after.newCrossings, 1);
  assert.equal(after.points[0].counted, true);

  const later = sampleTimeline(tl, 0.3, { lineY });
  assert.equal(later.newCrossings, 0);
  assert.equal(later.points[0].counted, true);
});

test("does not count a plant that starts already below the line", () => {
  const tl = createTrackTimeline(0);
  const lineY = 250;
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 300, y: 300, score: 0.7 }] });
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [{ x: 300, y: 360, score: 0.7 }] });

  const s1 = sampleTimeline(tl, 0.0, { lineY });
  const s2 = sampleTimeline(tl, 0.1, { lineY });
  assert.equal(s1.newCrossings + s2.newCrossings, 0);
  assert.equal(s2.points[0].counted, false);
});

test("counts a plant that misses frames right over the line and reappears below", () => {
  const tl = createTrackTimeline(0);
  const lineY = 250;
  pushDetection(tl, { time: 0.0, width: 960, height: 540, points: [{ x: 300, y: 180, score: 0.7 }] });
  pushDetection(tl, { time: 0.05, width: 960, height: 540, points: [{ x: 300, y: 215, score: 0.7 }] });
  pushDetection(tl, { time: 0.1, width: 960, height: 540, points: [] });
  pushDetection(tl, { time: 0.15, width: 960, height: 540, points: [] });
  pushDetection(tl, { time: 0.2, width: 960, height: 540, points: [{ x: 300, y: 310, score: 0.7 }] });

  let total = 0;
  for (const t of [0.0, 0.05, 0.1, 0.15, 0.2]) {
    total += sampleTimeline(tl, t, { lineY }).newCrossings;
  }
  assert.equal(total, 1);
});

test("counts two plants in different rows crossing simultaneously", () => {
  const tl = createTrackTimeline(0);
  const lineY = 250;
  pushDetection(tl, {
    time: 0.0,
    width: 960,
    height: 540,
    points: [
      { x: 240, y: 200, score: 0.7 },
      { x: 660, y: 200, score: 0.7 },
    ],
  });
  pushDetection(tl, {
    time: 0.1,
    width: 960,
    height: 540,
    points: [
      { x: 240, y: 280, score: 0.7 },
      { x: 660, y: 280, score: 0.7 },
    ],
  });

  sampleTimeline(tl, 0.0, { lineY });
  const crossed = sampleTimeline(tl, 0.1, { lineY });
  assert.equal(crossed.newCrossings, 2);
});
