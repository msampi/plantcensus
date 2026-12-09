import assert from "node:assert/strict";
import test from "node:test";

import { followPoints, placePoints } from "./follow.js";

function image(width, height, paint) {
  const gray = new Uint8Array(width * height);
  gray.fill(30);
  paint(gray, width);
  return { gray, width, height };
}

function stamp(gray, width, x, y) {
  for (let dy = -4; dy <= 4; dy += 1) {
    for (let dx = -4; dx <= 4; dx += 1) {
      gray[(y + dy) * width + (x + dx)] = (dx + dy) % 2 === 0 ? 220 : 20;
    }
  }
}

test("a point follows a small shift to the next frame", () => {
  const previous = image(80, 60, (gray, width) => stamp(gray, width, 30, 24));
  const next = image(80, 60, (gray, width) => stamp(gray, width, 34, 27));
  const [moved] = followPoints(previous, next, [{ x: 30, y: 24 }]);
  assert.equal(moved.x, 34);
  assert.equal(moved.y, 27);
});

test("a detection is placed on the current frame after a longer shift", () => {
  const reference = image(160, 120, (gray, width) => stamp(gray, width, 40, 36));
  const current = image(160, 120, (gray, width) => stamp(gray, width, 58, 70));
  const [moved] = placePoints(reference, current, [{ x: 40, y: 36 }]);
  assert.equal(moved.x, 58);
  assert.equal(moved.y, 70);
});

test("a flat patch does not jump", () => {
  const frame = image(80, 60, () => {});
  const [moved] = followPoints(frame, frame, [{ x: 40, y: 30 }]);
  assert.equal(moved.x, 40);
  assert.equal(moved.y, 30);
});