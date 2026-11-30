import type { Box } from '../types';
import { anchorPoint, iou, normalizeBox, pointInBox } from './index';

const b = (x1: number, y1: number, x2: number, y2: number): Box => ({ x1, y1, x2, y2 });
const area = b(0.2, 0.2, 0.8, 0.8);

test('point inside area', () => expect(pointInBox({ x: 0.5, y: 0.5 }, area)).toBe(true));
test('point outside area', () => expect(pointInBox({ x: 0.1, y: 0.5 }, area)).toBe(false));
test('point on the area edge is inside', () => {
  expect(pointInBox({ x: 0.8, y: 0.5 }, area)).toBe(true);
  expect(pointInBox({ x: 0.5, y: 1 }, b(0, 0, 1, 1))).toBe(true);
});
test('point on the left and top edges is inside', () => {
  expect(pointInBox({ x: 0.2, y: 0.5 }, area)).toBe(true);
  expect(pointInBox({ x: 0.5, y: 0.2 }, area)).toBe(true);
});
test('normalizeBox rejects a zero or invalid frame size', () => {
  expect(() => normalizeBox(b(0, 0, 10, 10), 0, 480)).toThrow(RangeError);
  expect(() => normalizeBox(b(0, 0, 10, 10), 640, NaN)).toThrow(RangeError);
});
test('iou identical = 1', () => expect(iou(b(0, 0, 0.2, 0.2), b(0, 0, 0.2, 0.2))).toBe(1));
test('iou disjoint = 0', () => expect(iou(b(0, 0, 0.1, 0.1), b(0.5, 0.5, 0.6, 0.6))).toBe(0));
test('iou partial', () =>
  expect(iou(b(0, 0, 0.2, 0.2), b(0.1, 0, 0.3, 0.2))).toBeCloseTo(1 / 3));
test('iou of zero-area boxes = 0', () =>
  expect(iou(b(0.1, 0.1, 0.1, 0.1), b(0.1, 0.1, 0.1, 0.1))).toBe(0));
test('anchor is bottom-centre', () => {
  const p = anchorPoint(b(0.2, 0.1, 0.4, 0.9));
  expect(p.x).toBeCloseTo(0.3); // (0.2 + 0.4) / 2 is 0.30000000000000004 in floating point
  expect(p.y).toBe(0.9);
});
test('normalizeBox scales and clamps', () =>
  expect(normalizeBox(b(-10, 0, 320, 480), 640, 480)).toEqual(b(0, 0, 0.5, 1)));
