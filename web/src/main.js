import "@fontsource/montserrat/400.css";
import "@fontsource/montserrat/600.css";
import "@fontsource/montserrat/700.css";
import { sceneSize } from "./geometry.js";

const fileInput = document.querySelector("#file");
const status = document.querySelector("#status");
const player = document.querySelector("#player");
const video = document.querySelector("#video");
const overlay = document.querySelector("#overlay");
const count = document.querySelector("#count");
const timing = document.querySelector("#timing");
const playButton = document.querySelector("#play");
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
  if (!lastResult) return;
  context.lineWidth = 1.5 * ratio;
  context.strokeStyle = "#2456d6";
  for (const point of lastResult.points) {
    const x = (point.x / lastResult.width) * overlay.width;
    const y = (point.y / lastResult.height) * overlay.height;
    const arm = Math.max(8 * ratio, overlay.width * 0.012);
    context.beginPath();
    context.moveTo(x - arm, y);
    context.lineTo(x + arm, y);
    context.moveTo(x, y - arm);
    context.lineTo(x, y + arm);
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

function showResult(result) {
  if (result.clip !== clip) return;
  lastResult = result;
  count.textContent = String(result.points.length);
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

function hold(milliseconds) {
  return new Promise((resolve) => {
    window.setTimeout(resolve, milliseconds);
  });
}

async function playbackLoop(token) {
  playButton.textContent = "Pausar";
  while (playing && token === runId && video.currentTime < video.duration - 0.05) {
    setStatus("Analizando este cuadro…");
    try {
      showResult(await analyzeCurrentFrame());
    } catch (error) {
      playing = false;
      if (token === runId) {
        playButton.textContent = "Reproducir y detectar";
        setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
      }
      return;
    }
    if (!playing || token !== runId) break;
    setStatus("Modelo listo");
    await hold(280);
    if (!playing || token !== runId) break;
    const next = Math.min(video.duration, video.currentTime + 0.3);
    if (next <= video.currentTime + 0.01) break;
    await seek(next);
    updateClock();
  }
  if (token !== runId) return;
  playing = false;
  playButton.textContent = "Reproducir y detectar";
  if (modelReady) setStatus("Modelo listo");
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
  playing = false;
  runId += 1;
  clip += 1;
  playButton.textContent = "Reproducir y detectar";
  if (objectUrl) URL.revokeObjectURL(objectUrl);
  objectUrl = URL.createObjectURL(file);
  lastResult = null;
  count.textContent = "–";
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

video.addEventListener("error", () => {
  setStatus("Este navegador no puede reproducir ese video.");
});

playButton.addEventListener("click", () => {
  if (!video.src || !modelReady) return;
  if (playing) {
    playing = false;
    runId += 1;
    playButton.textContent = "Reproducir y detectar";
    if (modelReady) setStatus("Modelo listo");
    return;
  }
  playing = true;
  playbackLoop(++runId);
});

let scrubToken = 0;

scrubber.addEventListener("input", () => {
  playing = false;
  runId += 1;
  playButton.textContent = "Reproducir y detectar";
  clock.textContent = `${formatTime(Number(scrubber.value))} / ${formatTime(video.duration)}`;
});

scrubber.addEventListener("change", async () => {
  if (!modelReady || video.readyState < 2) return;
  const token = ++scrubToken;
  playing = false;
  runId += 1;
  setStatus("Analizando este cuadro…");
  try {
    await seek(Number(scrubber.value));
    if (token !== scrubToken) return;
    showResult(await analyzeCurrentFrame());
    if (token === scrubToken) setStatus("Modelo listo");
  } catch (error) {
    if (token === scrubToken) {
      setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
    }
  }
});

window.addEventListener("resize", draw);
new ResizeObserver(draw).observe(video);
