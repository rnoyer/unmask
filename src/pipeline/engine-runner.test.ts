import { BAG, PERSON, SETTINGS, between, timeline } from '../core/event-engine/testing/script';
import type { Detection } from '../core/types';
import { createEngineRunner } from './engine-runner';
import type { NativeDetectionsEvent } from './native';
import { FakeNative } from './testing/fake-native';

const when = (cond: boolean, d: Detection) => (cond ? [d] : []);
const leavesBag = (t: number) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 3000, 30000), BAG)];

/** Plan 1 frames as native onDetections events (flat boxes). */
const asEvents = (frames: ReturnType<typeof timeline>): NativeDetectionsEvent[] =>
  frames.map((f) => ({
    t: f.t,
    frameWidth: 480,
    frameHeight: 640,
    detections: f.detections.map((d) => ({ cls: d.cls, score: d.score, ...d.box })),
  }));

test('runnerStartsAndKeepsClip', () => {
  const native = new FakeNative();
  const runner = createEngineRunner(native, () => SETTINGS);
  for (const e of asEvents(timeline(30000, leavesBag))) runner.onDetections(e);
  expect(native.clipCalls()).toEqual([
    ['startClip', true],
    ['finishClip', true, 'new_bag'],
  ]);
  expect(native.phases()).toEqual(['recording', 'tail', 'idle']);
});

test('runnerIgnoresMalformedEvent', () => {
  const native = new FakeNative();
  const runner = createEngineRunner(native, () => SETTINGS);
  expect(() => runner.onDetections({ t: 0 } as never)).not.toThrow();
  expect(() => runner.onDetections(null as never)).not.toThrow();
  expect(() => runner.onDetections({ t: Number.NaN, detections: [] } as never)).not.toThrow();
  expect(native.calls).toEqual([]);
});

test('runner drops unknown classes and bad boxes but keeps the frame', () => {
  const native = new FakeNative();
  const runner = createEngineRunner(native, () => SETTINGS);
  for (const e of asEvents(timeline(30000, leavesBag))) {
    e.detections.push({ cls: 'bicycle', score: 1, x1: 0, y1: 0, x2: 1, y2: 1 });
    e.detections.push({ cls: 'person', score: 1, x1: Number.NaN, y1: 0, x2: 1, y2: 1 });
    runner.onDetections(e);
  }
  expect(native.clipCalls()).toEqual([
    ['startClip', true],
    ['finishClip', true, 'new_bag'],
  ]);
});

test('runner stop finishes a recording clip', () => {
  const native = new FakeNative();
  const runner = createEngineRunner(native, () => SETTINGS);
  for (const e of asEvents(timeline(2000, leavesBag))) runner.onDetections(e);
  runner.stop(2200);
  expect(native.clipCalls()).toEqual([
    ['startClip', true],
    ['finishClip', true, 'stopped'],
  ]);
  expect(native.phases().at(-1)).toBe('idle');
});

test('a failing native call does not throw out of the runner (review #5)', () => {
  // The native pipeline was killed: its clip calls throw ERR_NOT_RUNNING.
  const warn = jest.spyOn(console, 'warn').mockImplementation(() => {});
  const native = new FakeNative();
  native.finishClip = () => {
    throw new Error('ERR_NOT_RUNNING');
  };
  const runner = createEngineRunner(native, () => SETTINGS);
  for (const e of asEvents(timeline(2000, leavesBag))) runner.onDetections(e);
  expect(() => runner.stop(2200)).not.toThrow();
  expect(native.phases().at(-1)).toBe('idle');
  expect(warn).toHaveBeenCalled();
  warn.mockRestore();
});

test('restart finishes a recording clip, reports idle, then runs a fresh engine (re-review #1)', () => {
  const native = new FakeNative();
  const runner = createEngineRunner(native, () => SETTINGS);
  const events = asEvents(timeline(30000, leavesBag));
  for (const e of events.filter((e) => e.t <= 2000)) runner.onDetections(e);
  runner.restart(2100);
  expect(native.clipCalls()).toEqual([
    ['startClip', true],
    ['finishClip', true, 'stopped'],
  ]);
  expect(native.phases().at(-1)).toBe('idle');
  // The fresh engine confirms the person again and opens a new clip.
  for (const e of asEvents(timeline(2000, () => [PERSON])).map((e) => ({ ...e, t: e.t + 3000 }))) runner.onDetections(e);
  expect(native.clipCalls().at(-1)).toEqual(['startClip', true]);
});

test('restart while idle calls nothing native', () => {
  const native = new FakeNative();
  const { restart } = createEngineRunner(native, () => SETTINGS);
  restart(100); // also works detached from the runner object
  expect(native.calls).toEqual([]);
});
