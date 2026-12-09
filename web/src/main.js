import "@fontsource/montserrat/400.css";
import "@fontsource/montserrat/600.css";
import "@fontsource/montserrat/700.css";
import { createPlantCounter, resetPlantCounter, stepPlantCounter } from "./counting.js";
import { sceneSize } from "./geometry.js";
import { stabilize } from "./motion.js";

const COUNTING_ENABLED = false;

const fileInput = document.querySelector("#file");
const status = document.querySelector("#status");
const player = document.querySelector("#player");
const video = document.querySelector("#video");
const overlay = document.querySelector("#overlay");
const totalCount = document.querySelector("#total-count");
const timing = document.querySelector("#timing");
const playButton = document.querySelector("#play");
const speed = document.querySelector("#speed");
const countLineInput = document.querySelector("#count-line");
const scrubber = document.querySelector("#scrubber");
const clock = document.querySelector("#clock");

const worker = new Worker(new URL("./worker.js", import.meta.url), { type: "module" });
const capture = document.createElement("canvas");
const captureContext = capture.getContext("2d", { willReadFrequently: true });

let modelReady = false;
let playing = false;
let runId = 0;
let clip = 0;
let objectUrl = "";
let lastResult = null;
const pending = new Map();
let nextId = 0;
const plantCounter = createPlantCounter();
let countLineY = Number(countLineInput.value);
let glideToken = 0;

function setStatus(text) {
  status.textContent = text;
}

function formatTime(seconds) {
  if (!Number.isFinite(seconds)) return "0:00.0";
  const safe = Math.max(0, seconds);
  const whole = Math.floor(safe);
  const tenths = Math.floor((safe - whole) * 10);
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, "0")}.${tenths}`;
}

function updateClock() {
  clock.textContent = `${formatTime(video.currentTime)} / ${formatTime(video.duration)}`;
  if (!scrubber.matches(":active") && Number.isFinite(video.duration)) {
    scrubber.value = String(video.currentTime);
  }
}

function draw() {
  const bounds = video.getBoundingClientRect();
  const ratio = window.devicePixelRatio || 1;
  overlay.width = Math.max(1, Math.round(bounds.width * ratio));
  overlay.height = Math.max(1, Math.round(bounds.height * ratio));
  const context = overlay.getContext("2d");
  context.clearRect(0, 0, overlay.width, overlay.height);
  if (COUNTING_ENABLED) {
    const linePx = countLineY * overlay.height;
    const dash = 8 * ratio;
    context.save();
    context.strokeStyle = "rgba(255, 90, 120, 0.95)";
    context.lineWidth = Math.max(2 * ratio, 2);
    context.setLineDash([dash, dash * 0.75]);
    context.beginPath();
    context.moveTo(0, linePx);
    context.lineTo(overlay.width, linePx);
    context.stroke();
    context.restore();
  }
  if (!lastResult || lastResult.points.length === 0) return;
  const ahead = playing ? Math.min(0.4, Math.max(0, video.currentTime - lastResult.time)) : 0;
  const points = lastResult.points.map((point) => ({
    x: point.x + (point.vx || 0) * ahead,
    y: point.y + (point.vy || 0) * ahead,
  }));
  const radius = Math.max(5 * ratio, Math.min(overlay.width, overlay.height) * 0.01);
  context.lineWidth = Math.max(1.5 * ratio, radius * 0.4);
  for (const point of points) {
    const x = (point.x / lastResult.width) * overlay.width;
    const y = (point.y / lastResult.height) * overlay.height;
    context.beginPath();
    context.arc(x, y, radius, 0, Math.PI * 2);
    context.fillStyle = "#ffd84a";
    context.fill();
    context.strokeStyle = "rgba(24, 18, 0, 0.65)";
    context.stroke();
  }
}

function analyzeCurrentFrame() {
  if (!modelReady || video.readyState < 2) return Promise.reject(new Error("El video todavía no está listo."));
  const { width, height } = sceneSize(video.videoWidth, video.videoHeight);
  capture.width = width;
  capture.height = height;
  captureContext.drawImage(video, 0, 0, width, height);
  const frame = captureContext.getImageData(0, 0, width, height);
  const id = ++nextId;
  const requestClip = clip;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    worker.postMessage(
      {
        type: "frame",
        id,
        clip: requestClip,
        time: video.currentTime,
        width,
        height,
        buffer: frame.data.buffer,
      },
      [frame.data.buffer],
    );
  });
}

function updateTotalLabel() {
  totalCount.textContent = String(plantCounter.total);
}

function stopGlide() {
  glideToken += 1;
}

function startGlide() {
  const token = ++glideToken;
  const tick = () => {
    if (token !== glideToken || !playing) return;
    draw();
    requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
}

function showResult(result, options = {}) {
  if (result.clip !== clip) return;
  if (playing && lastResult) {
    const dt = result.time - lastResult.time;
    const ahead = Math.min(0.4, Math.max(0, dt));
    const previous = lastResult.points.map((point) => ({
      x: point.x + (point.vx || 0) * ahead,
      y: point.y + (point.vy || 0) * ahead,
    }));
    result.points = stabilize(previous, result.points, dt, result.width, result.height);
  } else {
    result.points = result.points.map((point) => ({ ...point, vx: 0, vy: 0 }));
  }
  lastResult = result;
  if (COUNTING_ENABLED && options.countCrossings) {
    const lineY = countLineY * result.height;
    stepPlantCounter(plantCounter, result.points, lineY, result.width, result.height);
    updateTotalLabel();
  }
  timing.textContent = `Marcas del segundo ${formatTime(result.time)} · ${Math.round(result.elapsed)} ms`;
  draw();
}

function seek(time) {
  return new Promise((resolve) => {
    if (Math.abs(video.currentTime - time) < 0.001) {
      resolve();
      return;
    }
    const finish = () => {
      video.removeEventListener("seeked", finish);
      resolve();
    };
    video.addEventListener("seeked", finish);
    video.currentTime = time;
  });
}

function whenFrameAvailable() {
  if (video.readyState >= 2 && !video.seeking) return Promise.resolve();
  return new Promise((resolve, reject) => {
    const finish = () => {
      if (video.readyState < 2 || video.seeking) return;
      cleanup();
      resolve();
    };
    const fail = () => {
      cleanup();
      reject(new Error("Este navegador no puede reproducir ese video."));
    };
    const cleanup = () => {
      video.removeEventListener("seeked", finish);
      video.removeEventListener("loadeddata", finish);
      video.removeEventListener("canplay", finish);
      video.removeEventListener("error", fail);
    };
    video.addEventListener("seeked", finish);
    video.addEventListener("loadeddata", finish);
    video.addEventListener("canplay", finish);
    video.addEventListener("error", fail);
  });
}

function playbackFinished() {
  return Number.isFinite(video.duration) && !video.seeking && video.currentTime >= video.duration - 0.05;
}

function stopPlayback() {
  playing = false;
  runId += 1;
  stopGlide();
  video.pause();
  playButton.textContent = COUNTING_ENABLED ? "Reproducir y contar" : "Reproducir y detectar";
  draw();
}

function analyzeVisibleFrame() {
  if (!modelReady || video.readyState < 2 || !video.src) {
    if (modelReady) setStatus("Modelo listo");
    return;
  }
  const token = runId;
  setStatus("Analizando este cuadro…");
  analyzeCurrentFrame()
    .then((result) => {
      if (token !== runId || playing) return;
      showResult(result);
      setStatus("Modelo listo");
    })
    .catch((error) => {
      if (token !== runId || playing) return;
      setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
    });
}

async function playbackLoop(token) {
  playButton.textContent = "Pausar";
  setStatus("Reproduciendo");
  while (playing && token === runId) {
    try {
      await whenFrameAvailable();
      if (!playing || token !== runId) return;
      if (playbackFinished()) break;
      showResult(await analyzeCurrentFrame(), { countCrossings: true });
    } catch (error) {
      if (token !== runId) return;
      stopPlayback();
      setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
      return;
    }
  }
  if (token !== runId) return;
  stopPlayback();
  analyzeVisibleFrame();
}

async function analyzeFirstFrame() {
  if (!modelReady || video.readyState < 2 || !video.src) return;
  setStatus("Analizando el primer cuadro…");
  try {
    showResult(await analyzeCurrentFrame());
    setStatus("Modelo listo");
  } catch (error) {
    setStatus(error instanceof Error ? error.message : "No se pudo analizar el primer cuadro.");
  }
}

worker.addEventListener("message", (event) => {
  const message = event.data;
  if (message.type === "ready") {
    modelReady = true;
    if (video.readyState >= 2 && video.src) analyzeFirstFrame();
    else setStatus("Modelo listo. Adjuntá un video de un surco.");
    return;
  }
  if (message.type === "result") {
    pending.get(message.id)?.resolve(message);
    pending.delete(message.id);
    return;
  }
  if (message.type === "error") {
    if (message.id) {
      pending.get(message.id)?.reject(new Error(message.message));
      pending.delete(message.id);
    } else {
      setStatus(message.message);
    }
  }
});

worker.postMessage({ type: "load" });

fileInput.addEventListener("change", () => {
  const file = fileInput.files?.[0];
  if (!file) return;
  stopPlayback();
  clip += 1;
  if (objectUrl) URL.revokeObjectURL(objectUrl);
  objectUrl = URL.createObjectURL(file);
  lastResult = null;
  resetPlantCounter(plantCounter);
  updateTotalLabel();
  timing.textContent = "";
  player.hidden = false;
  video.src = objectUrl;
  setStatus(modelReady ? "Cargando el video…" : "Cargando el modelo…");
});

video.addEventListener("loadedmetadata", () => {
  scrubber.max = String(video.duration || 0);
  scrubber.value = "0";
  updateClock();
});

video.addEventListener("loadeddata", () => {
  if (!modelReady) {
    setStatus("El video está listo. El modelo sigue cargando…");
    return;
  }
  analyzeFirstFrame();
});

video.addEventListener("timeupdate", updateClock);

video.addEventListener("ended", () => {
  if (!playing || !playbackFinished()) return;
  stopPlayback();
  analyzeVisibleFrame();
});

video.addEventListener("error", () => {
  setStatus("Este navegador no puede reproducir ese video.");
});

speed.addEventListener("change", () => {
  video.playbackRate = Number(speed.value);
});

playButton.addEventListener("click", () => {
  if (!video.src || !modelReady) return;
  if (playing) {
    stopPlayback();
    analyzeVisibleFrame();
    return;
  }
  if (playbackFinished() || video.ended) {
    video.currentTime = 0;
    resetPlantCounter(plantCounter);
    updateTotalLabel();
  }
  playing = true;
  video.playbackRate = Number(speed.value);
  const token = ++runId;
  startGlide();
  video.play().catch(() => {
    if (token !== runId) return;
    stopPlayback();
    setStatus("Este navegador no pudo reproducir el video.");
  });
  playbackLoop(token);
});

let scrubToken = 0;

scrubber.addEventListener("input", () => {
  stopPlayback();
  clock.textContent = `${formatTime(Number(scrubber.value))} / ${formatTime(video.duration)}`;
});

scrubber.addEventListener("change", async () => {
  if (!modelReady || video.readyState < 2) return;
  const token = ++scrubToken;
  stopPlayback();
  const generation = runId;
  setStatus("Analizando este cuadro…");
  try {
    await seek(Number(scrubber.value));
    if (token !== scrubToken || generation !== runId || playing) return;
    showResult(await analyzeCurrentFrame());
    if (token === scrubToken) setStatus("Modelo listo");
  } catch (error) {
    if (token === scrubToken) {
      setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
    }
  }
});

countLineInput.addEventListener("input", () => {
  countLineY = Number(countLineInput.value);
  draw();
});

window.addEventListener("resize", draw);
new ResizeObserver(draw).observe(video);
