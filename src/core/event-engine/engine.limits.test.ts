import type { Detection } from '../types';
import { createEngineState, stepEngine, stopEngine } from './engine';
import { BAG, PERSON, SETTINGS, between, run, timeline } from './testing/script';
import type { EngineCommand, FinishReason } from './types';

const S = (t: number, pre: boolean): EngineCommand => ({ type: 'startClip', t, includePreRoll: pre });
const F = (t: number, keep: boolean, reason: FinishReason): EngineCommand => ({ type: 'finishClip', t, keep, reason });
const when = (cond: boolean, d: Detection) => (cond ? [d] : []);
const leavesBag = (t: number) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 3000, 30000), BAG)];

test('lingering person, no new bag, hits the cap → discard, next clip starts without pre-roll', () => {
  const r = run(timeline(80000, (t) => when(between(t, 0, 69800), PERSON)));
  expect(r.commands).toEqual([S(1000, true), F(51000, false, 'max_length'), S(51000, false), F(71800, false, 'no_new_bag')]);
});

test('cap without pre-roll counts from startClip', () => {
  const r = run(timeline(80000, (t) => when(between(t, 0, 69800), PERSON)), { ...SETTINGS, preRollEnabled: false });
  expect(r.commands).toEqual([S(1000, false), F(61000, false, 'max_length'), S(61000, false), F(71800, false, 'no_new_bag')]);
});

describe('cap keeps a clip only with a new bag (user, 2026-12-04)', () => {
  const lingering = (t: number) => when(between(t, 0, 69800), PERSON);

  test('new bag seen during the clip → keep', () => {
    const r = run(timeline(80000, (t) => [...lingering(t), ...when(between(t, 20000, 80000), BAG)]));
    expect(r.commands.slice(0, 3)).toEqual([S(1000, true), F(51000, true, 'max_length'), S(51000, false)]);
  });

  test('bag put down just before the cap (not yet stable) → keep', () => {
    const r = run(timeline(80000, (t) => [...lingering(t), ...when(between(t, 50400, 80000), BAG)]));
    expect(r.commands.slice(0, 2)).toEqual([S(1000, true), F(51000, true, 'max_length')]);
  });

  test('bag that was there before the visit → discard', () => {
    const r = run(
      timeline(80000, (t) => [...when(between(t, 2000, 69800), PERSON), BAG]),
    );
    expect(r.commands.slice(0, 2)).toEqual([S(3000, true), F(53000, false, 'max_length')]);
  });

  test('new bag seen only in the previous clip → this clip is discarded', () => {
    const r = run(timeline(130000, (t) => [...when(between(t, 0, 119800), PERSON), ...when(between(t, 20000, 30000), BAG)]));
    expect(r.commands.slice(0, 4)).toEqual([S(1000, true), F(51000, true, 'max_length'), S(51000, false), F(111000, false, 'max_length')]);
  });
});

test('cap cuts the tail short', () => {
  const r = run(timeline(30000, leavesBag), { ...SETTINGS, maxClipLengthMs: 20000 });
  expect(r.commands).toEqual([S(1000, true), F(11000, true, 'new_bag')]);
});

test('person arriving during the tail ends the clip and starts a new one', () => {
  const r = run(timeline(30000, (t) => [...leavesBag(t), ...when(between(t, 8000, 9800), PERSON)]));
  expect(r.commands).toEqual([S(1000, true), F(9000, true, 'new_bag'), S(9000, false), F(11800, false, 'no_new_bag')]);
});

test('stale or duplicate frame is ignored', () => {
  const { state } = run(timeline(2000, () => [PERSON]));
  for (const t of [state.lastT!, 1500]) {
    const r = stepEngine(state, { t, detections: [] }, SETTINGS);
    expect(r.commands).toEqual([]);
    expect(r.state).toEqual(state);
  }
});

test('inference stall with person still present keeps recording', () => {
  const r = run(
    timeline(30000, (t) => {
      if (between(t, 3200, 19800)) return null;
      return when(between(t, 0, 3000) || between(t, 20000, 24800), PERSON);
    }),
  );
  expect(r.commands).toEqual([S(1000, true), F(26800, false, 'no_new_bag')]);
  expect(r.phaseAt(20000)).toBe('recording');
});

test('stopEngine keeps an open clip', () => {
  const { state } = run(timeline(3000, () => [PERSON]));
  const r = stopEngine(state, 3000);
  expect(r.commands).toEqual([F(3000, true, 'stopped')]);
  expect(r.state.phase).toBe('idle');
});

test('stopEngine when idle does nothing', () => expect(stopEngine(createEngineState(), 0).commands).toEqual([]));

describe('review fixes', () => {
  test('intermittent new bag cannot hold deciding open: kept after 2 × bagStableMs', () => {
    const r = run(
      timeline(60000, (t) => [...when(between(t, 0, 4800), PERSON), ...when(t >= 5600 && t % 1400 === 0, BAG)]),
    );
    expect(r.commands).toEqual([S(1000, true), F(15800, true, 'new_bag')]);
  });

  test('bag carried away at 1 fps is not kept as new', () => {
    const r = run(timeline(30000, (t) => (between(t, 0, 6000) ? [PERSON, BAG] : []), 1000));
    expect(r.commands).toEqual([S(1000, true), F(8000, false, 'no_new_bag')]);
  });

  test('cap after everyone left, across a slow frame, opens no empty clip', () => {
    const r = run(
      timeline(30000, (t) => (between(t, 10000, 10800) ? null : when(between(t, 0, 9600), PERSON))),
      { ...SETTINGS, maxClipLengthMs: 20000 },
    );
    expect(r.commands).toEqual([S(1000, true), F(11000, false, 'max_length')]);
  });

  test('cap hit after everyone left (no new bag) discards the clip without opening an empty one', () => {
    const r = run(timeline(30000, (t) => when(between(t, 0, 9800), PERSON)), { ...SETTINGS, maxClipLengthMs: 20000 });
    expect(r.commands).toEqual([S(1000, true), F(11000, false, 'max_length')]);
    expect(r.phaseAt(11000)).toBe('idle');
  });

  test('NaN or infinite timestamp is ignored', () => {
    const { state } = run(timeline(2000, () => [PERSON]));
    for (const t of [NaN, Infinity]) {
      const r = stepEngine(state, { t, detections: [] }, SETTINGS);
      expect(r.commands).toEqual([]);
      expect(r.state).toBe(state);
    }
  });

  test('frames slower than 1 s apart still confirm a person', () => {
    const r = run(timeline(6600, () => [PERSON], 1100));
    expect(r.commands[0]).toEqual(S(1100, true));
  });

  test('new bag missed for over 1 s while deciding is still kept', () => {
    const r = run(
      timeline(30000, (t) => [
        ...when(between(t, 0, 4800), PERSON),
        ...when(between(t, 5600, 30000) && !between(t, 6000, 7200), BAG),
      ]),
    );
    expect(r.commands).toEqual([S(1000, true), F(14400, true, 'new_bag')]);
  });

  test('a stray bag frame does not revive a carried bag as stable', () => {
    const r = run(
      timeline(30000, (t) => (between(t, 0, 4800) ? [PERSON, BAG] : t === 6600 ? [BAG] : [])),
    );
    expect(r.commands).toEqual([S(1000, true), F(8600, false, 'no_new_bag')]);
  });

  test('personExitMs 0 does not loop clips while the person stays', () => {
    const r = run(timeline(10000, (t) => when(between(t, 0, 4000), PERSON)), { ...SETTINGS, personExitMs: 0 });
    expect(r.commands).toEqual([S(1000, true), F(4200, false, 'no_new_bag')]);
  });
});
