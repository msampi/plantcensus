function deadzone(width, height) {
  return Math.max(14, Math.min(width, height) * 0.035);
}

export function stabilize(previous, points, dt, width, height) {
  const held = points.map((point) => ({ ...point, vx: 0, vy: 0 }));
  if (!previous || previous.length === 0 || !(dt > 0) || dt > 1) return held;
  const gate = Math.max(48, Math.min(width, height) * 0.18);
  const still = deadzone(width, height);
  const pairs = [];
  for (let nextIndex = 0; nextIndex < points.length; nextIndex += 1) {
    for (let previousIndex = 0; previousIndex < previous.length; previousIndex += 1) {
      const dx = points[nextIndex].x - previous[previousIndex].x;
      const dy = points[nextIndex].y - previous[previousIndex].y;
      const dist = Math.hypot(dx, dy);
      if (dist <= gate) pairs.push({ nextIndex, previousIndex, dist, dx, dy });
    }
  }
  pairs.sort((a, b) => a.dist - b.dist);
  const usedNext = new Set();
  const usedPrevious = new Set();
  for (const pair of pairs) {
    if (usedNext.has(pair.nextIndex) || usedPrevious.has(pair.previousIndex)) continue;
    usedNext.add(pair.nextIndex);
    usedPrevious.add(pair.previousIndex);
    const point = held[pair.nextIndex];
    if (pair.dist <= still) {
      point.x = previous[pair.previousIndex].x;
      point.y = previous[pair.previousIndex].y;
      continue;
    }
    point.vx = pair.dx / dt;
    point.vy = pair.dy / dt;
  }
  return held;
}
