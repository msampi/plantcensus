import assert from "node:assert/strict";
import test from "node:test";

import { createPlantCounter, resetPlantCounter, stepPlantCounter } from "./counting.js";

test("counts when a track crosses the line from above to below", () => {
  const counter = createPlantCounter();
  const lineY = 100;
  stepPlantCounter(counter, [{ x: 50, y: 80 }], lineY, 200, 200);
  stepPlantCounter(counter, [{ x: 52, y: 120 }], lineY, 200, 200);
  assert.equal(counter.total, 1);
});

test("does not count twice for the same track", () => {
  const counter = createPlantCounter();
  const lineY = 100;
  stepPlantCounter(counter, [{ x: 50, y: 80 }], lineY, 200, 200);
  stepPlantCounter(counter, [{ x: 50, y: 120 }], lineY, 200, 200);
  stepPlantCounter(counter, [{ x: 50, y: 140 }], lineY, 200, 200);
  assert.equal(counter.total, 1);
});

test("counts a large downward step between analyses", () => {
  const counter = createPlantCounter();
  const lineY = 300;
  stepPlantCounter(counter, [{ x: 100, y: 180 }], lineY, 960, 540);
  stepPlantCounter(counter, [{ x: 110, y: 420 }], lineY, 960, 540);
  assert.equal(counter.total, 1);
});

test("counts after one missed analysis", () => {
  const counter = createPlantCounter();
  const lineY = 300;
  stepPlantCounter(counter, [{ x: 100, y: 180 }], lineY, 960, 540);
  stepPlantCounter(counter, [], lineY, 960, 540);
  stepPlantCounter(counter, [{ x: 108, y: 430 }], lineY, 960, 540);
  assert.equal(counter.total, 1);
});

test("does not count a center that first appears below the line", () => {
  const counter = createPlantCounter();
  stepPlantCounter(counter, [{ x: 100, y: 400 }], 300, 960, 540);
  stepPlantCounter(counter, [{ x: 100, y: 460 }], 300, 960, 540);
  assert.equal(counter.total, 0);
});

test("counts two plants in the same row without swapping them", () => {
  const counter = createPlantCounter();
  const lineY = 250;
  stepPlantCounter(
    counter,
    [
      { x: 100, y: 160 },
      { x: 100, y: 40 },
    ],
    lineY,
    960,
    540,
  );
  stepPlantCounter(
    counter,
    [
      { x: 100, y: 340 },
      { x: 100, y: 150 },
    ],
    lineY,
    960,
    540,
  );
  stepPlantCounter(
    counter,
    [
      { x: 100, y: 470 },
      { x: 100, y: 320 },
    ],
    lineY,
    960,
    540,
  );
  assert.equal(counter.total, 2);
});

test("reset clears the total", () => {
  const counter = createPlantCounter();
  const lineY = 100;
  stepPlantCounter(counter, [{ x: 50, y: 80 }], lineY, 200, 200);
  stepPlantCounter(counter, [{ x: 50, y: 120 }], lineY, 200, 200);
  resetPlantCounter(counter);
  assert.equal(counter.total, 0);
  assert.equal(counter.tracks.length, 0);
});