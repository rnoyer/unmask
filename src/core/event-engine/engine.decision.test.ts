import { DEFAULT_SETTINGS } from '../settings';
import type { Detection } from '../types';
import { BAG, BAG_BOTTOM, PERSON, PERSON_B, PERSON_OUTSIDE, between, run, timeline } from './testing/script';
import type { EngineCommand, FinishReason } from './types';

const S = (t: number, pre: boolean): EngineCommand => ({ type: 'startClip', t, includePreRoll: pre });
const F = (t: number, keep: boolean, reason: FinishReason): EngineCommand => ({ type: 'finishClip', t, keep, reason });
const tl = (at: (t: number) => Detection[] | null) => timeline(30000, at);
const when = (cond: boolean, d: Detection) => (cond ? [d] : []);

test('person confirmed after personConfirm starts a clip with pre-roll', () => {
  const r = run(tl((t) => when(between(t, 0, 4800), PERSON)));
  expect(r.commands[0]).toEqual(S(1000, true));
  expect(r.phaseAt(800)).toBe('idle');
  expect(r.phaseAt(1000)).toBe('recording');
});

test('person shorter than personConfirm starts nothing', () =>
  expect(run(tl((t) => when(between(t, 0, 800), PERSON))).commands).toEqual([]));

test("single missed frame doesn't reset confirmation", () => {
  const r = run(tl((t) => (t === 400 ? [] : when(between(t, 0, 1400), PERSON))));
  expect(r.commands[0]).toEqual(S(1000, true));
});

test('person outside the area is ignored', () =>
  expect(run(tl((t) => when(between(t, 0, 5000), PERSON_OUTSIDE))).commands).toEqual([]));

test('default whole-image area: bag at the frame bottom counts', () => {
  const r = run(
    tl((t) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 3000, 30000), BAG_BOTTOM)]),
    DEFAULT_SETTINGS,
  );
  expect(r.commands).toEqual([S(1000, true), F(11800, true, 'new_bag')]);
});

test('person passes carrying a bag → discard', () => {
  const r = run(tl((t) => (between(t, 0, 4800) ? [PERSON, BAG] : [])));
  expect(r.commands).toEqual([S(1000, true), F(6800, false, 'no_new_bag')]);
});

const leavesBag = (t: number) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 3000, 30000), BAG)];

test('person leaves a bag → keep with tail', () => {
  const r = run(tl(leavesBag));
  expect(r.commands).toEqual([S(1000, true), F(11800, true, 'new_bag')]);
  expect(r.phaseAt(6800)).toBe('tail');
});

test('pre-existing bag → discard', () => {
  const r = run(tl((t) => [BAG, ...when(between(t, 2000, 4800), PERSON)]));
  expect(r.commands).toEqual([S(3000, true), F(6800, false, 'no_new_bag')]);
});

test('bag hidden by the person until they leave → keep once stable', () => {
  const r = run(tl((t) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 5600, 30000), BAG)]));
  expect(r.commands).toEqual([S(1000, true), F(12600, true, 'new_bag')]);
});

test('flickering bag in deciding is not lost', () => {
  const r = run(
    tl((t) => [...when(between(t, 0, 4800), PERSON), ...when(between(t, 5600, 30000) && t !== 6400, BAG)]),
  );
  expect(r.commands).toEqual([S(1000, true), F(12600, true, 'new_bag')]);
});

test('two people → one clip, decided when the last leaves', () => {
  const r = run(
    tl((t) => [
      ...when(between(t, 0, 4800), PERSON),
      ...when(between(t, 3000, 9800), PERSON_B),
      ...when(between(t, 4000, 30000), BAG),
    ]),
  );
  expect(r.commands).toEqual([S(1000, true), F(16800, true, 'new_bag')]);
});

test('kept bag joins the snapshot', () => {
  const r = run(tl((t) => [...leavesBag(t), ...when(between(t, 15000, 17800), PERSON)]));
  expect(r.commands).toEqual([
    S(1000, true),
    F(11800, true, 'new_bag'),
    S(16000, true),
    F(19800, false, 'no_new_bag'),
  ]);
});
