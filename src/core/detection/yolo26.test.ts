import { computeLetterbox, decodeYolo26 } from './yolo26';

const ms = { person: 0.5, trash_bag: 0.4 };
const opts = { frameWidth: 640, frameHeight: 480, inputSize: 320, minScore: ms };

test('letterbox params', () =>
  expect(computeLetterbox(640, 480, 320)).toEqual({ scale: 0.5, padX: 0, padY: 40 }));

test('decodes and unmaps a bag row', () => {
  const [d] = decodeYolo26(new Float32Array([80, 140, 160, 200, 0.9, 1]), 1, opts);
  expect(d.cls).toBe('trash_bag');
  expect(d.box.x1).toBeCloseTo(0.25);
  expect(d.box.y1).toBeCloseTo(200 / 480);
  expect(d.box.x2).toBeCloseTo(0.5);
  expect(d.box.y2).toBeCloseTo(320 / 480);
});

test('drops below per-class threshold', () =>
  expect(decodeYolo26(new Float32Array([80, 140, 160, 200, 0.3, 1]), 1, opts)).toEqual([]));

test('drops unknown class id', () =>
  expect(decodeYolo26(new Float32Array([80, 140, 160, 200, 0.9, 5]), 1, opts)).toEqual([]));

test('clamps boxes leaking into padding', () => {
  const [d] = decodeYolo26(new Float32Array([0, 0, 400, 300, 0.9, 0]), 1, opts);
  expect(d.box).toEqual({ x1: 0, y1: 0, x2: 1, y2: 1 });
});

test('drops box entirely inside padding', () =>
  expect(decodeYolo26(new Float32Array([10, 0, 50, 30, 0.9, 0]), 1, opts)).toEqual([]));

test('output shorter than rows × 6 throws', () =>
  expect(() => decodeYolo26(new Float32Array([80, 140, 160, 200, 0.9, 1]), 2, opts)).toThrow(RangeError));
