import * as ort from "onnxruntime-web/wasm";

import { findPeaks, mergePoints, peakToScene, tileOrigins, tileTensor } from "./geometry.js";

ort.env.wasm.numThreads = 1;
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

async function detect(data, width, height) {
  const pixels = new Uint8ClampedArray(data);
  const points = [];
  for (const tile of tileOrigins(width, height)) {
    const tensor = new ort.Tensor("float32", tileTensor(pixels, width, height, tile), [1, 3, 384, 384]);
    try {
      const output = await session.run({ [inputName]: tensor });
      const logits = output[outputName].data;
      for (const peak of findPeaks(logits)) points.push(peakToScene(peak, tile));
      output[outputName].dispose?.();
    } finally {
      tensor.dispose?.();
    }
  }
  return mergePoints(points, width, height);
}

self.onmessage = async (event) => {
  const message = event.data;
  if (message.type === "load") {
    try {
      await loadModel();
      self.postMessage({ type: "ready" });
    } catch (error) {
      self.postMessage({ type: "error", message: error instanceof Error ? error.message : "No se pudo cargar el modelo." });
    }
    return;
  }
  if (message.type !== "frame" || !session) return;
  const started = performance.now();
  try {
    const points = await detect(message.buffer, message.width, message.height);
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
