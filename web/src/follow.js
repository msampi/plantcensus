const HALF = 7;
const FRAME_RADIUS = 12;
const PLACE_RADIUS = 48;
const PLACE_STEP = 4;

export function downsample(image) {
  const width = Math.max(1, Math.round(image.width / 2));
  const height = Math.max(1, Math.round(image.height / 2));
  if (width === image.width && height === image.height) return image;
  const gray = new Uint8Array(width * height);
  const xScale = image.width / width;
  const yScale = image.height / height;
  for (let y = 0; y < height; y += 1) {
    const sourceY = Math.min(image.height - 1, Math.round(y * yScale));
    for (let x = 0; x < width; x += 1) {
      const sourceX = Math.min(image.width - 1, Math.round(x * xScale));
      gray[y * width + x] = image.gray[sourceY * image.width + sourceX];
    }
  }
  return { gray, width, height };
}

export function grayFromRGBA(data, width, height) {
  const gray = new Uint8Array(width * height);
  for (let i = 0, p = 0; i < data.length; i += 4, p += 1) {
    gray[p] = (data[i] * 77 + data[i + 1] * 150 + data[i + 2] * 29) >> 8;
  }
  return { gray, width, height };
}

function patchSad(source, sx, sy, target, tx, ty, half) {
  if (sx - half < 0 || sy - half < 0 || sx + half >= source.width || sy + half >= source.height) {
    return Number.POSITIVE_INFINITY;
  }
  if (tx - half < 0 || ty - half < 0 || tx + half >= target.width || ty + half >= target.height) {
    return Number.POSITIVE_INFINITY;
  }
  const span = half * 2 + 1;
  let sad = 0;
  for (let dy = -half; dy <= half; dy += 1) {
    let sourceIndex = (sy + dy) * source.width + (sx - half);
    let targetIndex = (ty + dy) * target.width + (tx - half);
    for (let dx = 0; dx < span; dx += 1) {
      sad += Math.abs(source.gray[sourceIndex] - target.gray[targetIndex]);
      sourceIndex += 1;
      targetIndex += 1;
    }
  }
  return sad;
}

function search(source, sx, sy, target, centerX, centerY, radius, step) {
  let bestX = centerX;
  let bestY = centerY;
  let bestSad = patchSad(source, sx, sy, target, centerX, centerY, HALF);
  let secondSad = Number.POSITIVE_INFINITY;
  for (let oy = -radius; oy <= radius; oy += step) {
    for (let ox = -radius; ox <= radius; ox += step) {
      if (ox === 0 && oy === 0) continue;
      const sad = patchSad(source, sx, sy, target, centerX + ox, centerY + oy, HALF);
      if (sad < bestSad) {
        secondSad = bestSad;
        bestSad = sad;
        bestX = centerX + ox;
        bestY = centerY + oy;
      } else if (sad < secondSad) {
        secondSad = sad;
      }
    }
  }
  return { x: bestX, y: bestY, sad: bestSad, secondSad };
}

function accept(match) {
  const area = (HALF * 2 + 1) ** 2;
  const distinct = match.secondSad - match.sad > area * 2;
  const tight = match.sad < area * 10;
  return distinct || tight;
}

export function movePoints(source, target, points, radius, step) {
  if (!source || !target || source.width !== target.width || source.height !== target.height) return points;
  return points.map((point) => {
    const sx = Math.round(point.x);
    const sy = Math.round(point.y);
    const coarse = search(source, sx, sy, target, sx, sy, radius, step);
    const refined = step > 1 ? search(source, sx, sy, target, coarse.x, coarse.y, step, 1) : coarse;
    const chosen = refined.sad <= coarse.sad ? refined : coarse;
    if (!accept(chosen)) return { x: point.x, y: point.y, score: point.score };
    return { x: chosen.x, y: chosen.y, score: point.score };
  });
}

export function followPoints(previous, next, points) {
  return movePoints(previous, next, points, FRAME_RADIUS, 1);
}

export function placePoints(reference, current, points) {
  return movePoints(reference, current, points, PLACE_RADIUS, PLACE_STEP);
}
