/**
 * Sincroniza detecciones con un búfer de video retardado y seguimiento persistente.
 * - Usa doble umbral (estilo ByteTrack): >= 0.20 para confirmar plantas nuevas,
 *   >= 0.10 para mantener vivas plantas ya seguidas sin parpadeo.
 * - Si una planta se pierde 1..5 análisis y reaparece, rellena el hueco entre
 *   las dos detecciones reales antes de que el búfer muestre esos fotogramas.
 * - Filtra destellos de un solo fotograma en tierra/rastrojo.
 */

export const HIGH_CONFIDENCE = 0.2;
export const LOW_CONFIDENCE = 0.1;
export const STRONG_CONFIDENCE = 0.45;
export const CONFIRM_HITS = 2;
export const MAX_MISSES = 5;
export const MAX_MISS_SECONDS = 0.34;
const FADE_IN_SECONDS = 0.05;
const FADE_OUT_SECONDS = 0.08;
const SMOOTH_WINDOW_SECONDS = 0.13;
const MAX_SMOOTH_OFFSET = 14;

export function estimateConsensusShift(pointsA, pointsB, width, height) {
  if (!pointsA.length || !pointsB.length) return { dx: 0, dy: 0 };
  const maxStep = Math.max(60, Math.max(width, height) * 0.28);
  const tolerance = Math.max(18, Math.min(width, height) * 0.06);
  const vectors = [];

  for (let i = 0; i < pointsA.length; i += 1) {
    const a = pointsA[i];
    for (let j = 0; j < pointsB.length; j += 1) {
      const b = pointsB[j];
      const dx = b.x - a.x;
      const dy = b.y - a.y;
      const dist = Math.hypot(dx, dy);
      if (dist <= maxStep) vectors.push({ i, j, dx, dy, dist });
    }
  }

  if (vectors.length === 0) return { dx: 0, dy: 0 };

  let bestVotes = -1;
  let bestDist = Number.POSITIVE_INFINITY;
  let bestDx = 0;
  let bestDy = 0;

  for (const candidate of vectors) {
    let votes = 0;
    let sumDx = 0;
    let sumDy = 0;
    const seenA = new Set();
    const seenB = new Set();
    for (const other of vectors) {
      if (seenA.has(other.i) || seenB.has(other.j)) continue;
      if (Math.hypot(other.dx - candidate.dx, other.dy - candidate.dy) <= tolerance) {
        seenA.add(other.i);
        seenB.add(other.j);
        votes += 1;
        sumDx += other.dx;
        sumDy += other.dy;
      }
    }
    const meanDx = sumDx / votes;
    const meanDy = sumDy / votes;
    const mag = Math.hypot(meanDx, meanDy);
    if (votes > bestVotes || (votes === bestVotes && mag < bestDist)) {
      bestVotes = votes;
      bestDist = mag;
      bestDx = meanDx;
      bestDy = meanDy;
    }
  }

  return { dx: bestDx, dy: bestDy };
}

export function createTrackTimeline(startTime = 0) {
  return {
    startTime,
    lastTime: null,
    width: 0,
    height: 0,
    nextId: 1,
    tracks: [],
    lastHighPoints: [],
    recentCrossings: [],
  };
}

export function resetTrackTimeline(timeline, startTime = 0) {
  timeline.startTime = startTime;
  timeline.lastTime = null;
  timeline.width = 0;
  timeline.height = 0;
  timeline.nextId = 1;
  timeline.tracks = [];
  timeline.lastHighPoints = [];
  timeline.recentCrossings = [];
}

function insideBounds(x, y, width, height) {
  const pad = 12;
  return x >= -pad && y >= -pad && x <= width + pad && y <= height + pad;
}

function backfillMissedSamples(track, newTime, newX, newY) {
  const samples = track.samples;
  let lastObsIdx = samples.length - 1;
  while (lastObsIdx >= 0 && !samples[lastObsIdx].observed) {
    lastObsIdx -= 1;
  }
  if (lastObsIdx < 0 || lastObsIdx === samples.length - 1) return;
  const start = samples[lastObsIdx];
  const span = newTime - start.time;
  if (!(span > 0)) return;
  for (let i = lastObsIdx + 1; i < samples.length; i += 1) {
    const ratio = (samples[i].time - start.time) / span;
    samples[i].x = start.x + (newX - start.x) * ratio;
    samples[i].y = start.y + (newY - start.y) * ratio;
  }
}

function matchPool(tracks, candidates, shift, gate, alreadyMatchedTrackIds) {
  const pairs = [];
  for (const track of tracks) {
    if (alreadyMatchedTrackIds.has(track.id)) continue;
    const predX = track.x + shift.dx;
    const predY = track.y + shift.dy;
    for (let j = 0; j < candidates.length; j += 1) {
      const point = candidates[j];
      const residual = Math.hypot(point.x - predX, point.y - predY);
      if (residual <= gate) {
        pairs.push({ track, index: j, residual, predX, predY });
      }
    }
  }
  pairs.sort((a, b) => a.residual - b.residual);

  const usedTracks = new Set();
  const usedPoints = new Set();
  const matches = [];
  for (const pair of pairs) {
    if (usedTracks.has(pair.track.id) || usedPoints.has(pair.index)) continue;
    usedTracks.add(pair.track.id);
    usedPoints.add(pair.index);
    alreadyMatchedTrackIds.add(pair.track.id);
    matches.push(pair);
  }
  return { matches, usedPoints };
}

export function pushDetection(timeline, detection, options = {}) {
  const { time, width, height, points } = detection;
  if (timeline.lastTime !== null && time < timeline.lastTime - 0.05) {
    resetTrackTimeline(timeline, time);
  }
  if (timeline.lastTime !== null && Math.abs(time - timeline.lastTime) < 0.001) {
    return;
  }
  timeline.width = width;
  timeline.height = height;

  const highPoints = [];
  const lowPoints = [];
  for (const point of points) {
    const score = point.score ?? 1;
    if (score >= HIGH_CONFIDENCE) highPoints.push(point);
    else if (score >= LOW_CONFIDENCE) lowPoints.push(point);
  }

  const activeTracks = timeline.tracks.filter((track) => track.active);
  const shiftRef =
    timeline.lastHighPoints.length > 0
      ? timeline.lastHighPoints
      : activeTracks.map((track) => ({ x: track.x, y: track.y }));
  const shift = estimateConsensusShift(shiftRef, highPoints, width, height);

  const residualGate = Math.max(26, Math.min(width, height) * 0.095);
  const matchedTrackIds = new Set();

  // Paso 1: emparejar seguimientos activos con picos de alta confianza (>= 0.20)
  const highResult = matchPool(activeTracks, highPoints, shift, residualGate, matchedTrackIds);

  // Paso 2 (estilo ByteTrack): los seguimientos aún sin match buscan picos débiles (0.10..0.20)
  const lowResult = matchPool(activeTracks, lowPoints, shift, residualGate * 0.85, matchedTrackIds);

  const allMatches = [
    ...highResult.matches.map((m) => ({ ...m, point: highPoints[m.index], isHigh: true })),
    ...lowResult.matches.map((m) => ({ ...m, point: lowPoints[m.index], isHigh: false })),
  ];

  const matchedPositions = [];
  for (const match of allMatches) {
    const { track, point, isHigh } = match;
    const hadMisses = track.misses > 0;
    const x = point.x;
    const y = point.y;

    if (hadMisses) {
      backfillMissedSamples(track, time, x, y);
    }

    track.x = x;
    track.y = y;
    track.lastObservedTime = time;
    track.misses = 0;
    if (isHigh) {
      track.hits += 1;
      if (track.hits >= CONFIRM_HITS || (point.score ?? 1) >= STRONG_CONFIDENCE) {
        track.confirmed = true;
      }
    }
    track.samples.push({ time, x, y, observed: true });
    matchedPositions.push({ x, y });
  }

  // Seguimientos activos no detectados en este cuadro: avanzar por desplazamiento dominante
  for (const track of activeTracks) {
    if (matchedTrackIds.has(track.id)) continue;
    track.misses += 1;
    track.x += shift.dx;
    track.y += shift.dy;
    const missedDuration = time - track.lastObservedTime;
    const stillValid =
      track.confirmed &&
      track.misses <= MAX_MISSES &&
      missedDuration <= MAX_MISS_SECONDS &&
      insideBounds(track.x, track.y, width, height);

    if (stillValid) {
      track.samples.push({ time, x: track.x, y: track.y, observed: false });
    } else {
      track.active = false;
    }
  }

  // Abrir nuevos seguimientos solo con picos >= 0.20 que no dupliquen uno ya emparejado
  const duplicateGuard = Math.max(18, Math.min(width, height) * 0.04);
  for (let j = 0; j < highPoints.length; j += 1) {
    if (highResult.usedPoints.has(j)) continue;
    const point = highPoints[j];
    const tooClose = matchedPositions.some(
      (pos) => Math.hypot(point.x - pos.x, point.y - pos.y) <= duplicateGuard,
    );
    if (tooClose) continue;
    const confirmed =
      Boolean(options.confirmImmediately) || (point.score ?? 1) >= STRONG_CONFIDENCE;
    timeline.tracks.push({
      id: timeline.nextId++,
      active: true,
      confirmed,
      hits: 1,
      misses: 0,
      seenAbove: false,
      counted: false,
      x: point.x,
      y: point.y,
      lastObservedTime: time,
      samples: [{ time, x: point.x, y: point.y, observed: true }],
    });
  }

  // Podar historial viejo para acotar memoria
  const cutoff = time - 2.0;
  timeline.tracks = timeline.tracks.filter((track) => {
    if (!track.active && track.lastObservedTime < cutoff) return false;
    while (track.samples.length > 2 && track.samples[1].time < cutoff) {
      track.samples.shift();
    }
    return track.samples.length > 0;
  });

  timeline.lastTime = time;
  timeline.lastHighPoints = highPoints;
}

function interpolateLinear(samples, time) {
  if (samples.length === 0) return null;
  if (time <= samples[0].time) {
    return { x: samples[0].x, y: samples[0].y };
  }
  const last = samples[samples.length - 1];
  if (time >= last.time) {
    return { x: last.x, y: last.y };
  }
  for (let i = 0; i < samples.length - 1; i += 1) {
    const s0 = samples[i];
    const s1 = samples[i + 1];
    if (s0.time <= time && s1.time >= time) {
      const span = s1.time - s0.time;
      const t = span > 0.0001 ? (time - s0.time) / span : 1;
      return {
        x: s0.x + (s1.x - s0.x) * t,
        y: s0.y + (s1.y - s0.y) * t,
      };
    }
  }
  return { x: last.x, y: last.y };
}

/**
 * Regresión lineal local centrada en `time` sobre una ventana ±SMOOTH_WINDOW_SECONDS.
 * - Reproduce movimiento a velocidad constante con retraso 0.
 * - Amortigua el temblor chico (izquierda/derecha/arriba/abajo) entre análisis.
 * - Limita la desviación máxima respecto a la interpolación lineal por si hay un giro brusco.
 */
function interpolateTrackAt(samples, time) {
  const raw = interpolateLinear(samples, time);
  if (!raw || samples.length < 3) return raw;

  let count = 0;
  let hasBefore = false;
  let hasAfter = false;
  let W = 0;
  let T = 0;
  let T2 = 0;
  let X = 0;
  let TX = 0;
  let Y = 0;
  let TY = 0;

  for (let i = 0; i < samples.length; i += 1) {
    const sample = samples[i];
    const dt = sample.time - time;
    const dist = Math.abs(dt);
    if (dist > SMOOTH_WINDOW_SECONDS) continue;
    if (dt <= 0) hasBefore = true;
    if (dt >= 0) hasAfter = true;
    const norm = 1 - dist / SMOOTH_WINDOW_SECONDS;
    const w = (0.1 + 0.9 * norm * norm) * (sample.observed ? 1 : 0.45);
    W += w;
    T += w * dt;
    T2 += w * dt * dt;
    X += w * sample.x;
    TX += w * dt * sample.x;
    Y += w * sample.y;
    TY += w * dt * sample.y;
    count += 1;
  }

  if (count < 3 || !hasBefore || !hasAfter) return raw;
  const denom = W * T2 - T * T;
  if (!(denom > 1e-9)) return raw;

  const smoothX = (T2 * X - T * TX) / denom;
  const smoothY = (T2 * Y - T * TY) / denom;
  const dx = smoothX - raw.x;
  const dy = smoothY - raw.y;
  const offset = Math.hypot(dx, dy);
  if (offset > MAX_SMOOTH_OFFSET) {
    const scale = MAX_SMOOTH_OFFSET / offset;
    return { x: raw.x + dx * scale, y: raw.y + dy * scale };
  }
  return { x: smoothX, y: smoothY };
}

export function sampleTimeline(timeline, time, options = {}) {
  if (!timeline || timeline.width === 0 || timeline.height === 0) return null;
  const lineY = Number.isFinite(options.lineY) ? options.lineY : null;
  const dedupRadius = Math.max(20, Math.min(timeline.width, timeline.height) * 0.045);
  if (lineY !== null) {
    timeline.recentCrossings = timeline.recentCrossings.filter((entry) => time - entry.time <= 0.18);
  }

  const points = [];
  let newCrossings = 0;

  for (const track of timeline.tracks) {
    if (!track.confirmed || track.samples.length === 0) continue;
    const firstTime = track.samples[0].time;
    const endTime = track.active
      ? track.samples[track.samples.length - 1].time
      : track.lastObservedTime;

    if (time < firstTime - 0.005) continue;
    if (time > endTime + (track.active ? 0.15 : FADE_OUT_SECONDS)) continue;

    const pos = interpolateTrackAt(track.samples, time);
    if (!pos) continue;

    if (lineY !== null) {
      if (pos.y < lineY - 2 || track.samples[0].y < lineY - 2) {
        track.seenAbove = true;
      }
      if (!track.counted && track.seenAbove && pos.y >= lineY) {
        const duplicateCrossing = timeline.recentCrossings.some(
          (entry) => Math.abs(entry.x - pos.x) <= dedupRadius,
        );
        track.counted = true;
        if (!duplicateCrossing) {
          newCrossings += 1;
          timeline.recentCrossings.push({ time, x: pos.x });
        }
      }
    }

    let alpha = 1;
    if (firstTime > timeline.startTime + 0.05 && time - firstTime < FADE_IN_SECONDS) {
      alpha = Math.max(0.15, (time - firstTime) / FADE_IN_SECONDS);
    }
    if (!track.active && time > endTime) {
      alpha = Math.min(alpha, Math.max(0, 1 - (time - endTime) / FADE_OUT_SECONDS));
    }

    if (alpha > 0.08) {
      points.push({ x: pos.x, y: pos.y, alpha, counted: Boolean(track.counted) });
    }
  }

  return { width: timeline.width, height: timeline.height, points, newCrossings };
}
