/**
 * Sincroniza detecciones con un búfer de video retardado.
 * En lugar de adivinar hacia el futuro, interpola entre dos análisis reales
 * (d0 <= t <= d1) usando el desplazamiento dominante del cuadro para evitar
 * intercambiar plantas vecinas en surcos densos.
 */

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

export function interpolateDetections(d0, d1, time) {
  if (!d0 && !d1) return null;
  if (!d1 || (d0 && time <= d0.time)) {
    return {
      width: d0.width,
      height: d0.height,
      points: d0.points.map((point) => ({ x: point.x, y: point.y, alpha: 1 })),
    };
  }
  if (!d0 || time >= d1.time) {
    return {
      width: d1.width,
      height: d1.height,
      points: d1.points.map((point) => ({ x: point.x, y: point.y, alpha: 1 })),
    };
  }

  const span = d1.time - d0.time;
  if (!(span > 0.0005)) {
    return {
      width: d1.width,
      height: d1.height,
      points: d1.points.map((point) => ({ x: point.x, y: point.y, alpha: 1 })),
    };
  }

  const t = Math.min(1, Math.max(0, (time - d0.time) / span));
  const width = d1.width;
  const height = d1.height;
  const shift = estimateConsensusShift(d0.points, d1.points, width, height);
  const residualGate = Math.max(24, Math.min(width, height) * 0.09);

  const pairs = [];
  for (let i = 0; i < d0.points.length; i += 1) {
    const a = d0.points[i];
    const predictedX = a.x + shift.dx;
    const predictedY = a.y + shift.dy;
    for (let j = 0; j < d1.points.length; j += 1) {
      const b = d1.points[j];
      const residual = Math.hypot(b.x - predictedX, b.y - predictedY);
      if (residual <= residualGate) {
        pairs.push({ i, j, residual });
      }
    }
  }
  pairs.sort((a, b) => a.residual - b.residual);

  const usedA = new Set();
  const usedB = new Set();
  const points = [];

  for (const pair of pairs) {
    if (usedA.has(pair.i) || usedB.has(pair.j)) continue;
    usedA.add(pair.i);
    usedB.add(pair.j);
    const a = d0.points[pair.i];
    const b = d1.points[pair.j];
    points.push({
      x: a.x + (b.x - a.x) * t,
      y: a.y + (b.y - a.y) * t,
      alpha: 1,
    });
  }

  // Plantas que salen o solo aparecieron en d0: acompañan el desplazamiento y se atenúan
  for (let i = 0; i < d0.points.length; i += 1) {
    if (usedA.has(i)) continue;
    const a = d0.points[i];
    const x = a.x + shift.dx * t;
    const y = a.y + shift.dy * t;
    const alpha = 1 - t;
    if (alpha > 0.12 && x >= 0 && y >= 0 && x <= width && y <= height) {
      points.push({ x, y, alpha });
    }
  }

  // Plantas que recién entran en d1: aparecen suavemente siguiendo el mismo desplazamiento
  for (let j = 0; j < d1.points.length; j += 1) {
    if (usedB.has(j)) continue;
    const b = d1.points[j];
    const x = b.x - shift.dx * (1 - t);
    const y = b.y - shift.dy * (1 - t);
    const alpha = t;
    if (alpha > 0.12 && x >= 0 && y >= 0 && x <= width && y <= height) {
      points.push({ x, y, alpha });
    }
  }

  return { width, height, points };
}

export function sampleDetections(detections, time) {
  if (!detections || detections.length === 0) return null;
  if (time <= detections[0].time) {
    return interpolateDetections(detections[0], null, time);
  }
  const last = detections[detections.length - 1];
  if (time >= last.time) {
    return interpolateDetections(last, null, time);
  }
  let d0 = detections[0];
  let d1 = last;
  for (let i = 0; i < detections.length - 1; i += 1) {
    if (detections[i].time <= time && detections[i + 1].time >= time) {
      d0 = detections[i];
      d1 = detections[i + 1];
      break;
    }
  }
  return interpolateDetections(d0, d1, time);
}
