import type { Box } from '../types';
import { matchesAny, pruneTracks, updateTracks, type BagTrack } from './tracks';

const b = (x1: number, y1: number, x2: number, y2: number): Box => ({ x1, y1, x2, y2 });
// Dyadic coordinates so IoU values are exact in floating point.
const A = b(0, 0, 0.375, 0.125);
const A_HALF = b(0.125, 0, 0.5, 0.125); // iou(A, A_HALF) = 0.5
const A_FIFTH = b(0.25, 0, 0.625, 0.125); // iou(A, A_FIFTH) = 0.2
const D = b(0.5, 0.5, 0.875, 0.625);
const D_HALF = b(0.625, 0.5, 1, 0.625);
const track = (box: Box, firstSeen: number, lastSeen: number): BagTrack => ({ box, firstSeen, lastSeen });

test('new box creates a track', () =>
  expect(updateTracks([], [A], 100, 0.3)).toEqual([track(A, 100, 100)]));

test('overlapping box (IoU 0.5) updates box and lastSeen, keeps firstSeen', () =>
  expect(updateTracks([track(A, 0, 50)], [A_HALF], 100, 0.3)).toEqual([track(A_HALF, 0, 100)]));

test('box below threshold (IoU ≈ 0.2) creates a second track', () =>
  expect(updateTracks([track(A, 0, 50)], [A_FIFTH], 100, 0.3)).toEqual([
    track(A, 0, 50),
    track(A_FIFTH, 100, 100),
  ]));

test('two boxes vs two tracks: each goes to its best match', () => {
  // A_FIFTH overlaps A (0.2) less than A_HALF does (0.5); at threshold 0.1 both
  // could match A, so greedy-by-IoU must give A to A_HALF and A_FIFTH becomes new.
  const r = updateTracks([track(A, 0, 50), track(D, 10, 50)], [D_HALF, A_FIFTH, A_HALF], 100, 0.1);
  expect(r).toEqual([track(A_HALF, 0, 100), track(D_HALF, 10, 100), track(A_FIFTH, 100, 100)]);
});

test('unmatched track kept unchanged', () => {
  const t = track(D, 10, 50);
  const r = updateTracks([t], [A], 100, 0.3);
  expect(r[0]).toBe(t);
});

test('pruneTracks drops tracks with t − lastSeen > maxAgeMs and keeps == maxAgeMs', () =>
  expect(pruneTracks([track(A, 0, 100), track(D, 0, 99)], 1100, 1000)).toEqual([track(A, 0, 100)]));

test('matchesAny true at IoU exactly == threshold, false just below', () => {
  expect(matchesAny(A_HALF, [track(A, 0, 0)], 0.5)).toBe(true);
  expect(matchesAny(A_HALF, [track(A, 0, 0)], 0.5000001)).toBe(false);
});

test('inputs not mutated', () => {
  const tracks = Object.freeze([Object.freeze(track(A, 0, 50)), Object.freeze(track(D, 0, 50))]);
  const boxes = Object.freeze([Object.freeze(A_HALF), Object.freeze(b(0.9, 0.9, 1, 1))]);
  expect(() => updateTracks(tracks as BagTrack[], boxes as Box[], 100, 0.3)).not.toThrow();
  expect(() => pruneTracks(tracks as BagTrack[], 10000, 1000)).not.toThrow();
  expect(tracks[0]).toEqual(track(A, 0, 50));
});

test('track unseen longer than maxGapMs restarts its firstSeen', () => {
  expect(updateTracks([track(A, 0, 50)], [A_HALF], 2000, 0.3, 1000)).toEqual([track(A_HALF, 2000, 2000)]);
  expect(updateTracks([track(A, 0, 1000)], [A_HALF], 2000, 0.3, 1000)).toEqual([track(A_HALF, 0, 2000)]);
});
