import { iou } from '../geometry';
import type { Box } from '../types';

export type BagTrack = { box: Box; firstSeen: number; lastSeen: number };

/**
 * Match `boxes` to `tracks` greedily, highest IoU first (match = IoU ≥
 * threshold, at most one box per track). Matched tracks take the new box and
 * `lastSeen = t`; unmatched boxes become new tracks appended at the end;
 * unmatched tracks are returned as-is. A matched track unseen for more than
 * `maxGapMs` restarts its `firstSeen` (its continuous run was broken).
 * Inputs are never mutated.
 */
export function updateTracks(
  tracks: BagTrack[],
  boxes: Box[],
  t: number,
  iouThreshold: number,
  maxGapMs = Infinity,
): BagTrack[] {
  const pairs: { ti: number; bi: number; v: number }[] = [];
  tracks.forEach((tr, ti) =>
    boxes.forEach((box, bi) => {
      const v = iou(tr.box, box);
      if (v >= iouThreshold) pairs.push({ ti, bi, v });
    }),
  );
  pairs.sort((p, q) => q.v - p.v);

  const boxForTrack = new Map<number, number>();
  const usedBoxes = new Set<number>();
  for (const { ti, bi } of pairs) {
    if (boxForTrack.has(ti) || usedBoxes.has(bi)) continue;
    boxForTrack.set(ti, bi);
    usedBoxes.add(bi);
  }

  const updated = tracks.map((tr, ti) => {
    const bi = boxForTrack.get(ti);
    if (bi === undefined) return tr;
    const firstSeen = t - tr.lastSeen > maxGapMs ? t : tr.firstSeen;
    return { box: boxes[bi], firstSeen, lastSeen: t };
  });
  const added = boxes
    .filter((_, bi) => !usedBoxes.has(bi))
    .map((box) => ({ box, firstSeen: t, lastSeen: t }));
  return [...updated, ...added];
}

/** Drop tracks not seen for more than `maxAgeMs`. */
export function pruneTracks(tracks: BagTrack[], t: number, maxAgeMs: number): BagTrack[] {
  return tracks.filter((tr) => t - tr.lastSeen <= maxAgeMs);
}

export function matchesAny(box: Box, tracks: BagTrack[], iouThreshold: number): boolean {
  return tracks.some((tr) => iou(tr.box, box) >= iouThreshold);
}
