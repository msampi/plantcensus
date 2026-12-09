import * as ort from "onnxruntime-web/wasm";

import {
  KEEP_CONFIDENCE,
  SIZE,
  findPeaks,
  fullFrameTile,
  letterboxPeakToScene,
  mergePoints,
  peakToScene,
  rgbaToTensor,
  tileTensor,
} from "./geometry.js";

const threads = self.crossOriginIsolated ? Math.min(4, self.navigator.hardwareConcurrency || 1) : 1;
ort.env.wasm.numThreads = threads;
ort.env.wasm.wasmPaths = `${self.location.origin}/ort/`;

let session;
let inputName;
let outputName;

async function loadModel() {
  const response = await fetch("/models/maize_center_heatmap_v10.onnx");
  if (!response.ok) throw new Error("No se pudo leer el modelo de maíz.");
  const bytes = await response.arrayBuffer();
  session = await ort.InferenceSession.create(bytes, {
    executionProviders: ["wasm"],
    graphOptimizationLevel: "all",
  });
  inputName = session.inputNames[0];
  outputName = session.outputNames[0];
}

async function detect(data, width, height, rect) {
  const pixels = new Uint8ClampedArray(data);
  let tensorData;
  let mapPeak;

  if (rect) {
    tensorData = rgbaToTensor(pixels, SIZE);
    mapPeak = (peak) => letterboxPeakToScene(peak, rect, width, height);
  } else {
    const tile = fullFrameTile(width, height);
    tensorData = tileTensor(pixels, width, height, tile);
    mapPeak = (peak) => {
      const point = peakToScene(peak, tile);
      if (point.x < 0 || point.y < 0 || point.x >= width || point.y >= height) return null;
      return point;
    };
  }

  const tensor = new ort.Tensor("float32", tensorData, [1, 3, SIZE, SIZE]);
  try {
    const output = await session.run({ [inputName]: tensor });
    const logits = output[outputName].data;
    const points = [];
    for (const peak of findPeaks(logits, KEEP_CONFIDENCE)) {
      const point = mapPeak(peak);
      if (point) points.push(point);
    }
    output[outputName].dispose?.();
    return mergePoints(points, width, height);
  } finally {
    tensor.dispose?.();
  }
}

self.onmessage = async (event) => {
  const message = event.data;
  if (message.type === "load") {
    try {
      await loadModel();
      self.postMessage({ type: "ready" });
    } catch (error) {
      self.postMessage({
        type: "error",
        message: error instanceof Error ? error.message : "No se pudo cargar el modelo.",
      });
    }
    return;
  }
  if (message.type !== "frame" || !session) return;
  const started = performance.now();
  try {
    const points = await detect(message.buffer, message.width, message.height, message.rect);
    self.postMessage({
      type: "result",
      id: message.id,
      clip: message.clip,
      time: message.time,
      width: message.width,
      height: message.height,
      points,
      elapsed: performance.now() - started,
    });
  } catch (error) {
    self.postMessage({
      type: "error",
      id: message.id,
      message: error instanceof Error ? error.message : "El cuadro no se pudo analizar.",
    });
  }
};
