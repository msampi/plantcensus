export function createPlantCounter() {
  return {
    total: 0,
    nextId: 1,
    tracks: [],
  };
}

export function resetPlantCounter(counter) {
  counter.total = 0;
  counter.nextId = 1;
  counter.tracks = [];
}

function sideOf(y, lineY) {
  if (y < lineY - 1) return "above";
  if (y > lineY + 1) return "below";
  return "on";
}

function limits(track, sceneWidth, sceneHeight) {
  return {
    maxDx: Math.max(40, sceneWidth * 0.1),
    maxDown: Math.max(120, sceneHeight * (track.misses > 0 ? 0.7 : 0.5)),
    maxUp: Math.max(36, sceneHeight * 0.08),
  };
}

function canLink(track, point, sceneWidth, sceneHeight) {
  const { maxDx, maxDown, maxUp } = limits(track, sceneWidth, sceneHeight);
  const dx = Math.abs(point.x - track.x);
  const dy = point.y - track.y;
  if (dx > maxDx) return false;
  if (dy > maxDown) return false;
  if (dy < -maxUp) return false;
  return true;
}

/**
 * Asocia cada centro con el seguimiento que quedó justo arriba suyo.
 * Suma 1 cuando un seguimiento que estuvo arriba pasa debajo de la línea.
 * Tolera un análisis sin detección y un salto largo hacia abajo.
 */
export function stepPlantCounter(counter, points, lineY, sceneWidth, sceneHeight) {
  const ordered = points
    .map((point, pointIndex) => ({ point, pointIndex }))
    .sort((a, b) => b.point.y - a.point.y);
  const usedTracks = new Set();
  const usedPoints = new Set();
  const assignment = new Map();

  for (const { point, pointIndex } of ordered) {
    let bestTrack = null;
    let bestDy = Infinity;
    for (let trackIndex = 0; trackIndex < counter.tracks.length; trackIndex += 1) {
      if (usedTracks.has(trackIndex)) continue;
      const track = counter.tracks[trackIndex];
      if (!canLink(track, point, sceneWidth, sceneHeight)) continue;
      const dy = point.y - track.y;
      if (dy < bestDy) {
        bestDy = dy;
        bestTrack = trackIndex;
      }
    }
    if (bestTrack === null) continue;
    usedTracks.add(bestTrack);
    usedPoints.add(pointIndex);
    assignment.set(bestTrack, pointIndex);
  }

  const nextTracks = [];
  for (let trackIndex = 0; trackIndex < counter.tracks.length; trackIndex += 1) {
    const track = counter.tracks[trackIndex];
    const pointIndex = assignment.get(trackIndex);
    if (pointIndex === undefined) {
      if ((track.misses || 0) >= 1) continue;
      nextTracks.push({ ...track, misses: (track.misses || 0) + 1 });
      continue;
    }
    const point = points[pointIndex];
    const side = sideOf(point.y, lineY);
    const seenAbove = track.seenAbove || side === "above";
    let counted = track.counted;
    if (!counted && seenAbove && side === "below") {
      counter.total += 1;
      counted = true;
    }
    nextTracks.push({
      id: track.id,
      x: point.x,
      y: point.y,
      side,
      seenAbove,
      counted,
      misses: 0,
    });
  }

  for (let pointIndex = 0; pointIndex < points.length; pointIndex += 1) {
    if (usedPoints.has(pointIndex)) continue;
    const point = points[pointIndex];
    const side = sideOf(point.y, lineY);
    nextTracks.push({
      id: counter.nextId++,
      x: point.x,
      y: point.y,
      side,
      seenAbove: side === "above",
      counted: false,
      misses: 0,
    });
  }

  counter.tracks = nextTracks;
  return counter.total;
}
