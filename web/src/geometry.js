export const SIZE = 384;
export const CONFIDENCE = 0.2;
export const KEEP_CONFIDENCE = 0.1;
export const TILE_OVERLAP = 0.35;
export const MERGE_RADIUS = 0.025;
export const PEAK_RADIUS = 9;
export const MAX_SCENE_SIDE = 960;

export function sceneSize(sourceWidth, sourceHeight) {
  const scale = Math.min(1, MAX_SCENE_SIDE / Math.max(sourceWidth, sourceHeight));
  return {
    scale,
    width: Math.max(1, Math.round(sourceWidth * scale)),
    height: Math.max(1, Math.round(sourceHeight * scale)),
  };
}

export function tileOrigins(sceneWidth, sceneHeight, overlap = TILE_OVERLAP) {
  const side = Math.min(sceneWidth, sceneHeight);
  const stride = Math.max(1, Math.round(side * (1 - overlap)));
  const span = Math.max(sceneWidth, sceneHeight) - side;
  const positions = [];
  for (let position = 0; position <= span; position += stride) positions.push(position);
  if (positions.length === 0 || positions[positions.length - 1] !== span) positions.push(span);
  const horizontal = sceneWidth >= sceneHeight;
  return positions.map((position) => ({
    left: horizontal ? position : 0,
    top: horizontal ? 0 : position,
    side,
  }));
}

function pixel(data, width, x, y) {
  const index = (y * width + x) * 4;
  return [data[index], data[index + 1], data[index + 2]];
}

export function fullFrameTile(sceneWidth, sceneHeight) {
  const side = Math.max(sceneWidth, sceneHeight);
  return {
    left: (sceneWidth - side) / 2,
    top: (sceneHeight - side) / 2,
    side,
  };
}

export function letterboxRect(sourceWidth, sourceHeight, size = SIZE) {
  const scale = size / Math.max(1, sourceWidth, sourceHeight);
  const width = Math.max(1, Math.round(sourceWidth * scale));
  const height = Math.max(1, Math.round(sourceHeight * scale));
  return {
    x: Math.floor((size - width) / 2),
    y: Math.floor((size - height) / 2),
    width,
    height,
  };
}

export function rgbaToTensor(rgba, size = SIZE) {
  const plane = size * size;
  const input = new Float32Array(3 * plane);
  const inv = 1 / 255;
  for (let i = 0, p = 0; i < plane; i += 1, p += 4) {
    input[i] = rgba[p] * inv;
    input[plane + i] = rgba[p + 1] * inv;
    input[2 * plane + i] = rgba[p + 2] * inv;
  }
  return input;
}

export function letterboxPeakToScene(peak, rect, sceneWidth, sceneHeight) {
  const localX = peak.x - rect.x;
  const localY = peak.y - rect.y;
  if (localX < 0 || localY < 0 || localX >= rect.width || localY >= rect.height) {
    return null;
  }
  return {
    x: ((localX + 0.5) / rect.width) * sceneWidth,
    y: ((localY + 0.5) / rect.height) * sceneHeight,
    score: peak.score,
  };
}

function sampleBilinear(data, width, height, x, y) {
  if (x < 0 || y < 0 || x > width - 1 || y > height - 1) return [0, 0, 0];
  const maxX = width - 1;
  const maxY = height - 1;
  const cx = Math.min(maxX, Math.max(0, x));
  const cy = Math.min(maxY, Math.max(0, y));
  const x0 = Math.floor(cx);
  const y0 = Math.floor(cy);
  const x1 = Math.min(maxX, x0 + 1);
  const y1 = Math.min(maxY, y0 + 1);
  const tx = cx - x0;
  const ty = cy - y0;
  const corners = [
    pixel(data, width, x0, y0),
    pixel(data, width, x1, y0),
    pixel(data, width, x0, y1),
    pixel(data, width, x1, y1),
  ];
  return [0, 1, 2].map((channel) => {
    const top = corners[0][channel] + (corners[1][channel] - corners[0][channel]) * tx;
    const bottom = corners[2][channel] + (corners[3][channel] - corners[2][channel]) * tx;
    return top + (bottom - top) * ty;
  });
}

export function tileTensor(data, sceneWidth, sceneHeight, tile) {
  const input = new Float32Array(3 * SIZE * SIZE);
  const plane = SIZE * SIZE;
  for (let y = 0; y < SIZE; y += 1) {
    const sourceY = tile.top + (y * (tile.side - 1)) / (SIZE - 1);
    for (let x = 0; x < SIZE; x += 1) {
      const sourceX = tile.left + (x * (tile.side - 1)) / (SIZE - 1);
      const [red, green, blue] = sampleBilinear(data, sceneWidth, sceneHeight, sourceX, sourceY);
      const index = y * SIZE + x;
      input[index] = red / 255;
      input[plane + index] = green / 255;
      input[2 * plane + index] = blue / 255;
    }
  }
  return input;
}

export function findPeaks(logits, confidence = CONFIDENCE) {
  const minimum = Math.log(confidence / (1 - confidence));
  const candidates = [];
  for (let y = 1; y < SIZE - 1; y += 1) {
    for (let x = 1; x < SIZE - 1; x += 1) {
      const value = logits[y * SIZE + x];
      if (value < minimum) continue;
      const lowerNeighbor =
        value < logits[(y - 1) * SIZE + (x - 1)] ||
        value < logits[(y - 1) * SIZE + x] ||
        value < logits[(y - 1) * SIZE + (x + 1)] ||
        value < logits[y * SIZE + (x - 1)] ||
        value < logits[y * SIZE + (x + 1)] ||
        value < logits[(y + 1) * SIZE + (x - 1)] ||
        value < logits[(y + 1) * SIZE + x] ||
        value < logits[(y + 1) * SIZE + (x + 1)];
      if (lowerNeighbor) continue;
      candidates.push({ x, y, score: 1 / (1 + Math.exp(-value)) });
    }
  }
  candidates.sort((a, b) => b.score - a.score);
  const kept = [];
  for (const candidate of candidates) {
    const close = kept.some(
      (accepted) => Math.hypot(candidate.x - accepted.x, candidate.y - accepted.y) <= PEAK_RADIUS,
    );
    if (close) continue;
    kept.push(candidate);
    if (kept.length >= 200) break;
  }
  return kept;
}

export function peakToScene(peak, tile) {
  return {
    x: tile.left + (peak.x * (tile.side - 1)) / (SIZE - 1),
    y: tile.top + (peak.y * (tile.side - 1)) / (SIZE - 1),
    score: peak.score,
  };
}

export function mergePoints(points, sceneWidth, sceneHeight) {
  const sorted = [...points].sort((a, b) => b.score - a.score);
  const mergePixels = MERGE_RADIUS * Math.min(sceneWidth, sceneHeight);
  const merged = [];
  for (const candidate of sorted) {
    const duplicate = merged.some(
      (accepted) => Math.hypot(candidate.x - accepted.x, candidate.y - accepted.y) <= mergePixels,
    );
    if (!duplicate) merged.push(candidate);
  }
  return merged;
}
