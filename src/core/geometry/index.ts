import type { Box, Point } from '../types';

const clamp01 = (v: number): number => Math.min(1, Math.max(0, v));

/** Edge-inclusive containment test. */
export function pointInBox(p: Point, area: Box): boolean {
  return p.x >= area.x1 && p.x <= area.x2 && p.y >= area.y1 && p.y <= area.y2;
}

/** Intersection over union; 0 when the union has no area. */
export function iou(a: Box, b: Box): number {
  const w = Math.min(a.x2, b.x2) - Math.max(a.x1, b.x1);
  const h = Math.min(a.y2, b.y2) - Math.max(a.y1, b.y1);
  if (w <= 0 || h <= 0) return 0;
  const inter = w * h;
  const union = (a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - inter;
  return union > 0 ? inter / union : 0;
}

/** Bottom-centre of a box: where it touches the ground. */
export function anchorPoint(b: Box): Point {
  return { x: (b.x1 + b.x2) / 2, y: b.y2 };
}

/**
 * Scale a pixel box to 0-1 and clamp to the frame.
 * @throws RangeError when width or height is not a positive finite number.
 */
export function normalizeBox(pixelBox: Box, width: number, height: number): Box {
  if (!(width > 0 && height > 0 && Number.isFinite(width) && Number.isFinite(height))) {
    throw new RangeError(`invalid frame size ${width}×${height}`);
  }
  return {
    x1: clamp01(pixelBox.x1 / width),
    y1: clamp01(pixelBox.y1 / height),
    x2: clamp01(pixelBox.x2 / width),
    y2: clamp01(pixelBox.y2 / height),
  };
}
