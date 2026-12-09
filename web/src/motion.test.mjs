import assert from "node:assert/strict";
import test from "node:test";

import { stabilize } from "./motion.js";

test("a small shift keeps the previous center and does not slide", () => {
  const [point] = stabilize([{ x: 100, y: 80 }], [{ x: 108, y: 84, score: 0.8 }], 0.2, 960, 540);
  assert.equal(point.x, 100);
  assert.equal(point.y, 80);
  assert.equal(point.vx, 0);
  assert.equal(point.vy, 0);
});

test("a real move keeps the new center and its speed", () => {
  const [point] = stabilize([{ x: 100, y: 80 }], [{ x: 110, y: 140 }], 0.2, 960, 540);
  assert.equal(point.x, 110);
  assert.equal(point.y, 140);
  assert.equal(point.vx, 50);
  assert.equal(point.vy, 300);
});

test("a center without a previous match stays where it was detected", () => {
  const [point] = stabilize([{ x: 10, y: 10 }], [{ x: 400, y: 400 }], 0.2, 960, 540);
  assert.equal(point.x, 400);
  assert.equal(point.y, 400);
  assert.equal(point.vx, 0);
});

test("two centers do not exchange their speeds", () => {
  const points = stabilize(
    [
      { x: 20, y: 20 },
      { x: 160, y: 30 },
    ],
    [
      { x: 28, y: 80 },
      { x: 170, y: 90 },
    ],
    0.2,
    960,
    540,
  );
  assert.equal(points[0].x, 28);
  assert.equal(points[0].vy, 300);
  assert.equal(points[1].x, 170);
  assert.equal(points[1].vy, 300);
});
