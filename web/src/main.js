import "@fontsource/montserrat/400.css";
import "@fontsource/montserrat/600.css";
import "@fontsource/montserrat/700.css";
import { CONFIDENCE, SIZE, letterboxRect, sceneSize } from "./geometry.js";
import { createTrackTimeline, pushDetection, resetTrackTimeline, sampleTimeline } from "./sync.js";

const COUNTING_ENABLED = true;
const MAX_BUFFERED_FRAMES = 75;

const fileInput = document.querySelector("#file");
const status = document.querySelector("#status");
const player = document.querySelector("#player");
const video = document.querySelector("#video");
const overlay = document.querySelector("#overlay");
const overlayContext = overlay.getContext("2d");
const totalCount = document.querySelector("#total-count");
const timing = document.querySelector("#timing");
const playButton = document.querySelector("#play");
const resetCountButton = document.querySelector("#reset-count");
const speed = document.querySelector("#speed");
const countLineInput = document.querySelector("#count-line");
const scrubber = document.querySelector("#scrubber");
const clock = document.querySelector("#clock");

const worker = new Worker(new URL("./worker.js", import.meta.url), { type: "module" });
const capture = document.createElement("canvas");
capture.width = SIZE;
capture.height = SIZE;
const captureContext = capture.getContext("2d", { willReadFrequently: true });

let modelReady = false;
let playing = false;
let draining = false;
let runId = 0;
let clip = 0;
let objectUrl = "";
let lastResult = null;
const pending = new Map();
let nextId = 0;
let sessionTotal = 0;
let countLineY = Number(countLineInput.value);

let frameBuffer = [];
const trackTimeline = createTrackTimeline(0);
let avgInferWallMs = 90;
let warmupDone = false;
let playStartTime = 0;
let displayTime = 0;
let displayedTime = null;
let lastRafWall = 0;
let lastCapturedTime = -1;
let renderToken = 0;
let vfcId = null;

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

function updateClock(time = video.currentTime) {
  clock.textContent = `${formatTime(time)} / ${formatTime(video.duration)}`;
  if (!scrubber.matches(":active") && Number.isFinite(video.duration)) {
    scrubber.value = String(time);
  }
}

function desiredDelayMedia() {
  const rate = video.playbackRate || 1;
  const inferMedia = (avgInferWallMs / 1000) * rate;
  return Math.min(0.85, Math.max(0.24 * rate, inferMedia * 3.0 + 0.06 * rate));
}

function highConfidenceScene(result) {
  if (!result) return null;
  return {
    width: result.width,
    height: result.height,
    points: result.points.filter((point) => (point.score ?? 1) >= CONFIDENCE),
  };
}

function syncOverlaySize() {
  const bounds = video.getBoundingClientRect();
  const ratio = window.devicePixelRatio || 1;
  const width = Math.max(1, Math.round(bounds.width * ratio));
  const height = Math.max(1, Math.round(bounds.height * ratio));
  if (overlay.width !== width || overlay.height !== height) {
    overlay.width = width;
    overlay.height = height;
  }
  return ratio;
}

function paintPoints(scene, ratio) {
  if (!scene || !scene.points || scene.points.length === 0) return;
  const side = Math.max(28 * ratio, Math.min(overlay.width, overlay.height) * 0.09);
  const half = side / 2;
  const corner = Math.max(3 * ratio, side * 0.12);
  for (const point of scene.points) {
    const x = (point.x / scene.width) * overlay.width;
    const y = (point.y / scene.height) * overlay.height;
    const left = x - half;
    const top = y - half;
    const alpha = point.alpha ?? 1;
    overlayContext.save();
    overlayContext.globalAlpha = alpha;
    overlayContext.beginPath();
    overlayContext.roundRect(left, top, side, side, corner);
    overlayContext.lineWidth = 4.4 * ratio;
    overlayContext.strokeStyle = point.counted ? "rgba(6, 40, 22, 0.75)" : "rgba(24, 18, 0, 0.68)";
    overlayContext.stroke();
    overlayContext.lineWidth = 2.4 * ratio;
    overlayContext.strokeStyle = point.counted ? "#22c55e" : "#ffd84a";
    overlayContext.stroke();
    overlayContext.restore();
  }
}

function paintCountLine(ratio) {
  if (!COUNTING_ENABLED) return;
  const linePx = countLineY * overlay.height;
  const dash = 8 * ratio;
  overlayContext.save();
  overlayContext.strokeStyle = "rgba(255, 90, 120, 0.95)";
  overlayContext.lineWidth = Math.max(2 * ratio, 2);
  overlayContext.setLineDash([dash, dash * 0.75]);
  overlayContext.beginPath();
  overlayContext.moveTo(0, linePx);
  overlayContext.lineTo(overlay.width, linePx);
  overlayContext.stroke();
  overlayContext.restore();
}

function draw(background = null, scene = lastResult) {
  const ratio = syncOverlaySize();
  overlayContext.clearRect(0, 0, overlay.width, overlay.height);
  if (background) {
    overlayContext.drawImage(background, 0, 0, overlay.width, overlay.height);
  }
  paintCountLine(ratio);
  paintPoints(scene, ratio);
}

function clearFrameBuffer() {
  for (const entry of frameBuffer) {
    entry.bitmap.close?.();
  }
  frameBuffer = [];
}

function pushBufferedFrame(time, bitmap) {
  if (frameBuffer.length > 0 && time <= frameBuffer[frameBuffer.length - 1].time + 0.002) {
    bitmap.close?.();
    return;
  }
  frameBuffer.push({ time, bitmap });
  while (frameBuffer.length > MAX_BUFFERED_FRAMES) {
    const oldest = frameBuffer.shift();
    oldest?.bitmap.close?.();
  }
}

function snapshotVideoFrame(token, mediaTime) {
  if (video.readyState < 2 || !video.videoWidth) return;
  if (Math.abs(mediaTime - lastCapturedTime) < 0.004) return;
  lastCapturedTime = mediaTime;
  createImageBitmap(video)
    .then((bitmap) => {
      if (token !== renderToken || !playing) {
        bitmap.close?.();
        return;
      }
      pushBufferedFrame(mediaTime, bitmap);
    })
    .catch(() => {});
}

function scheduleVideoFrameCapture(token) {
  if (typeof video.requestVideoFrameCallback !== "function") return;
  const onFrame = (_now, metadata) => {
    if (token !== renderToken || !playing || draining) return;
    snapshotVideoFrame(token, metadata.mediaTime);
    vfcId = video.requestVideoFrameCallback(onFrame);
  };
  vfcId = video.requestVideoFrameCallback(onFrame);
}

function cancelVideoFrameCapture() {
  if (vfcId !== null && typeof video.cancelVideoFrameCallback === "function") {
    video.cancelVideoFrameCallback(vfcId);
  }
  vfcId = null;
}

function analyzeCurrentFrame() {
  if (!modelReady || video.readyState < 2) return Promise.reject(new Error("El video todavía no está listo."));
  const { width, height } = sceneSize(video.videoWidth, video.videoHeight);
  const rect = letterboxRect(width, height, SIZE);
  captureContext.fillStyle = "#000";
  captureContext.fillRect(0, 0, SIZE, SIZE);
  captureContext.drawImage(video, rect.x, rect.y, rect.width, rect.height);
  const frameTime = video.currentTime;
  const frame = captureContext.getImageData(0, 0, SIZE, SIZE);
  const id = ++nextId;
  const requestClip = clip;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    worker.postMessage(
      {
        type: "frame",
        id,
        clip: requestClip,
        time: frameTime,
        width,
        height,
        rect,
        buffer: frame.data.buffer,
      },
      [frame.data.buffer],
    );
  });
}

function updateTotalLabel() {
  totalCount.textContent = String(sessionTotal);
}

function resetCount() {
  sessionTotal = 0;
  updateTotalLabel();
  for (const track of trackTimeline.tracks) {
    track.counted = false;
    track.seenAbove = false;
  }
  trackTimeline.recentCrossings = [];
}

function recordDetection(result) {
  pushDetection(trackTimeline, result);
  if (result.elapsed > 0 && result.elapsed < 600) {
    avgInferWallMs = avgInferWallMs * 0.8 + result.elapsed * 0.2;
  }
}

function showResult(result) {
  if (result.clip !== clip) return;
  lastResult = result;
  if (playing) {
    recordDetection(result);
    const delayMs = Math.round((desiredDelayMedia() / (video.playbackRate || 1)) * 1000);
    timing.textContent = `Análisis ${Math.round(result.elapsed)} ms · búfer ${delayMs} ms`;
  } else {
    timing.textContent = `Marcas del segundo ${formatTime(result.time)} · ${Math.round(result.elapsed)} ms`;
    draw(null, highConfidenceScene(result));
  }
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
  draining = false;
  runId += 1;
  renderToken += 1;
  cancelVideoFrameCapture();
  clearFrameBuffer();
  resetTrackTimeline(trackTimeline, 0);
  displayedTime = null;
  video.pause();
  playButton.textContent = COUNTING_ENABLED ? "Reproducir y contar" : "Reproducir y detectar";
  draw(null, highConfidenceScene(lastResult));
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

function pickBufferedFrame(targetTime) {
  if (frameBuffer.length === 0) return null;
  let chosenIndex = 0;
  for (let i = 0; i < frameBuffer.length; i += 1) {
    if (frameBuffer[i].time <= targetTime) chosenIndex = i;
    else break;
  }
  // Liberar fotogramas ya mostrados (dejando solo el elegido y los futuros)
  while (chosenIndex > 0) {
    const old = frameBuffer.shift();
    old?.bitmap.close?.();
    chosenIndex -= 1;
  }
  return frameBuffer[0];
}

function startSyncedRender(token) {
  lastRafWall = performance.now();
  const hasVfc = typeof video.requestVideoFrameCallback === "function";
  if (hasVfc) scheduleVideoFrameCapture(token);

  const tick = (now) => {
    if (token !== renderToken || !playing) return;
    const dtWall = Math.min(0.1, Math.max(0, (now - lastRafWall) / 1000));
    lastRafWall = now;
    const rate = video.playbackRate || 1;

    if (!hasVfc && !draining && !video.paused && !video.ended) {
      snapshotVideoFrame(token, video.currentTime);
    }

    const delay = desiredDelayMedia();
    if (!draining) {
      const target = video.currentTime - delay;
      if (!warmupDone) {
        if (target >= playStartTime && frameBuffer.length > 0) {
          warmupDone = true;
          displayTime = playStartTime;
        }
      } else {
        const natural = displayTime + dtWall * rate;
        const blended = natural + (target - natural) * 0.15;
        displayTime = Math.min(video.currentTime, Math.max(displayTime, blended));
      }
    } else {
      displayTime += dtWall * rate;
    }

    const frame = pickBufferedFrame(warmupDone || draining ? displayTime : playStartTime);
    if (frame) {
      const lineY =
        COUNTING_ENABLED && trackTimeline.height > 0 ? countLineY * trackTimeline.height : undefined;
      const scene =
        sampleTimeline(trackTimeline, frame.time, { lineY }) || highConfidenceScene(lastResult);
      if (scene?.newCrossings) {
        sessionTotal += scene.newCrossings;
        updateTotalLabel();
      }
      draw(frame.bitmap, scene);
      displayedTime = frame.time;
      updateClock(frame.time);
    }

    if (draining) {
      const lastBuffered = frameBuffer[frameBuffer.length - 1];
      if (!lastBuffered || displayTime >= lastBuffered.time - 0.005) {
        stopPlayback();
        analyzeVisibleFrame();
        return;
      }
    }

    requestAnimationFrame(tick);
  };

  requestAnimationFrame(tick);
}

async function playbackLoop(token) {
  playButton.textContent = "Pausar";
  setStatus("Reproduciendo");
  let lastAnalyzedTime = -1;
  while (playing && !draining && token === runId) {
    try {
      await whenFrameAvailable();
      if (!playing || draining || token !== runId) return;
      if (playbackFinished()) break;
      if (Math.abs(video.currentTime - lastAnalyzedTime) < 0.005) {
        await new Promise((resolve) => requestAnimationFrame(resolve));
        continue;
      }
      lastAnalyzedTime = video.currentTime;
      const result = await analyzeCurrentFrame();
      if (!playing || token !== runId) return;
      showResult(result);
    } catch (error) {
      if (token !== runId) return;
      stopPlayback();
      setStatus(error instanceof Error ? error.message : "No se pudo analizar el cuadro.");
      return;
    }
  }
  if (token !== runId || !playing) return;
  draining = true;
  warmupDone = true;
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
  resetCount();
  timing.textContent = "";
  player.hidden = false;
  video.src = objectUrl;
  setStatus(modelReady ? "Cargando el video…" : "Cargando el modelo…");
});

video.addEventListener("loadedmetadata", () => {
  scrubber.max = String(video.duration || 0);
  scrubber.value = "0";
  updateClock(0);
});

video.addEventListener("loadeddata", () => {
  if (!modelReady) {
    setStatus("El video está listo. El modelo sigue cargando…");
    return;
  }
  analyzeFirstFrame();
});

video.addEventListener("timeupdate", () => {
  if (!playing) updateClock();
});

video.addEventListener("ended", () => {
  if (!playing) return;
  draining = true;
  warmupDone = true;
});

video.addEventListener("error", () => {
  setStatus("Este navegador no puede reproducir ese video.");
});

speed.addEventListener("change", () => {
  video.playbackRate = Number(speed.value);
});

playButton.addEventListener("click", async () => {
  if (!video.src || !modelReady) return;
  if (playing) {
    const pauseAt = displayedTime;
    stopPlayback();
    if (pauseAt !== null && Number.isFinite(pauseAt)) {
      await seek(pauseAt);
      updateClock(pauseAt);
    }
    analyzeVisibleFrame();
    return;
  }
  if (playbackFinished() || video.ended) {
    await seek(0);
    resetCount();
  }
  playing = true;
  draining = false;
  warmupDone = false;
  playStartTime = video.currentTime;
  displayTime = playStartTime;
  displayedTime = playStartTime;
  lastCapturedTime = -1;
  clearFrameBuffer();
  resetTrackTimeline(trackTimeline, playStartTime);
  if (lastResult && Math.abs(lastResult.time - playStartTime) < 0.08) {
    pushDetection(
      trackTimeline,
      {
        time: playStartTime,
        width: lastResult.width,
        height: lastResult.height,
        points: lastResult.points,
      },
      { confirmImmediately: true },
    );
  }
  // Congelar visualmente el fotograma inicial en el canvas durante el breve precargado (~240 ms)
  draw(video, highConfidenceScene(lastResult));

  const token = ++runId;
  const rToken = ++renderToken;
  snapshotVideoFrame(rToken, playStartTime);

  video.playbackRate = Number(speed.value);
  startSyncedRender(rToken);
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

resetCountButton.addEventListener("click", () => {
  resetCount();
  if (!playing) draw(null, highConfidenceScene(lastResult));
});

countLineInput.addEventListener("input", () => {
  countLineY = Number(countLineInput.value);
  if (!playing) draw(null, highConfidenceScene(lastResult));
});

window.addEventListener("resize", () => {
  if (!playing) draw(null, highConfidenceScene(lastResult));
});
new ResizeObserver(() => {
  if (!playing) draw(null, highConfidenceScene(lastResult));
}).observe(video);
