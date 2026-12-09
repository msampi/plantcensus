import assert from "node:assert/strict";
import test from "node:test";

import {
  SIZE,
  findPeaks,
  mergePoints,
  fullFrameTile,
  letterboxPeakToScene,
  letterboxRect,
  rgbaToTensor,
  sceneSize,
  tileOrigins,
  tileTensor,
} from "./geometry.js";

test("a wide frame becomes overlapping horizontal tiles", () => {
  const tiles = tileOrigins(960, 540);
  assert.deepEqual(
    tiles.map((tile) => tile.left),
    [0, 351, 420],
  );
  assert.equal(tiles.every((tile) => tile.top === 0 && tile.side === 540), true);
});

test("a wide frame fits one square with bars above and below", () => {
  assert.deepEqual(fullFrameTile(960, 540), { left: 0, top: -210, side: 960 });
});

test("letterbox rect centers a 16:9 frame inside 384x384 and maps peaks back", () => {
  const rect = letterboxRect(1920, 1080);
  assert.deepEqual(rect, { x: 0, y: 84, width: 384, height: 216 });
  assert.equal(letterboxPeakToScene({ x: 100, y: 20, score: 0.9 }, rect, 960, 540), null);
  const center = letterboxPeakToScene({ x: 191.5, y: 84 + 107.5, score: 0.9 }, rect, 960, 540);
  assert.ok(center);
  assert.ok(Math.abs(center.x - 480) < 0.01);
  assert.ok(Math.abs(center.y - 270) < 0.01);
});

test("rgbaToTensor converts flat RGBA pixels into channel-first float32", () => {
  const rgba = new Uint8ClampedArray(2 * 2 * 4);
  rgba[0] = 255;
  rgba[1] = 128;
  rgba[2] = 0;
  const tensor = rgbaToTensor(rgba, 2);
  assert.equal(tensor.length, 12);
  assert.ok(Math.abs(tensor[0] - 1) < 1e-6);
  assert.ok(Math.abs(tensor[4] - 128 / 255) < 1e-6);
  assert.equal(tensor[8], 0);
});

test("a square frame uses one tile", () => {
  assert.deepEqual(tileOrigins(800, 800), [{ left: 0, top: 0, side: 800 }]);
});

test("scene side stays within 960 pixels", () => {
  assert.deepEqual(sceneSize(1920, 1080), { scale: 0.5, width: 960, height: 540 });
});

test("peaks keep the strongest nearby center", () => {
  const logits = new Float32Array(SIZE * SIZE).fill(-8);
  logits[20 * SIZE + 20] = 4;
  logits[22 * SIZE + 22] = 2;
  logits[80 * SIZE + 90] = 3;
  const peaks = findPeaks(logits);
  assert.equal(peaks.length, 2);
  assert.deepEqual(
    peaks.map((peak) => [peak.x, peak.y]),
    [
      [20, 20],
      [90, 80],
    ],
  );
});

test("overlapping tile centers collapse to one point", () => {
  const merged = mergePoints(
    [
      { x: 10, y: 10, score: 0.4 },
      { x: 14, y: 12, score: 0.9 },
      { x: 200, y: 80, score: 0.5 },
    ],
    960,
    540,
  );
  assert.equal(merged.length, 2);
  assert.equal(merged[0].score, 0.9);
});

test("tile tensor is normalized RGB in channel-first order", () => {
  const data = new Uint8ClampedArray(4 * 4 * 4);
  data[0] = 255;
  data[1] = 0;
  data[2] = 0;
  const input = tileTensor(data, 2, 2, { left: 0, top: 0, side: 2 });
  assert.equal(input.length, 3 * SIZE * SIZE);
  assert.ok(input[0] > 0.9);
  assert.ok(input[SIZE * SIZE] < 0.1);
});
