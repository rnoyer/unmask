import { anchorPoint, pointInBox } from '../geometry';
import type { Settings } from '../settings';
import type { Box, DetectionFrame } from '../types';
import { GAP_FRAMES, SNAPSHOT_FORGET_MS, TRACK_GAP_MS } from './constants';
import { matchesAny, pruneTracks, updateTracks } from './tracks';
import type { EngineCommand, EngineState, FinishReason, StepResult } from './types';

export function createEngineState(): EngineState {
  return {
    phase: 'idle',
    lastT: null,
    personRunStart: null,
    lastPersonT: null,
    snapshot: [],
    candidates: [],
    clipStart: null,
    tailEnd: null,
    decideStart: null,
  };
}

/**
 * Advance the "bag deposited" state machine by one detection frame
 * (architecture §5). Pure: the input state is never mutated. Frames whose
 * timestamp is not after the last accepted one are ignored.
 */
export function stepEngine(prev: EngineState, frame: DetectionFrame, settings: Settings): StepResult {
  const { t } = frame;
  if (!Number.isFinite(t) || (prev.lastT !== null && t <= prev.lastT)) return { state: prev, commands: [] };

  const s: EngineState = { ...prev, lastT: t };
  const commands: EngineCommand[] = [];
  const persons: Box[] = [];
  const bags: Box[] = [];
  for (const d of frame.detections) {
    if (!pointInBox(anchorPoint(d.box), settings.area)) continue;
    (d.cls === 'person' ? persons : bags).push(d.box);
  }
  const thr = settings.iouThreshold;
  const gap = prev.lastT === null ? TRACK_GAP_MS : Math.max(TRACK_GAP_MS, GAP_FRAMES * (t - prev.lastT));
  const clipOpen = s.phase === 'recording' || s.phase === 'deciding';

  // 1. Observations
  if (persons.length > 0) {
    if (s.personRunStart === null || s.lastPersonT === null || t - s.lastPersonT > gap) {
      s.personRunStart = t;
    }
    s.lastPersonT = t;
  }
  const frozen = clipOpen || (s.lastPersonT !== null && t - s.lastPersonT <= gap);
  if (!frozen) s.snapshot = pruneTracks(updateTracks(s.snapshot, bags, t, thr, gap), t, SNAPSHOT_FORGET_MS);
  if (clipOpen) {
    const newBags = bags.filter((box) => !matchesAny(box, s.snapshot, thr));
    s.candidates = updateTracks(s.candidates, newBags, t, thr, gap);
  }

  // 2. Timers
  const confirmed =
    persons.length > 0 && s.personRunStart !== null && t - s.personRunStart >= settings.personConfirmMs;
  const start = (includePreRoll: boolean) => commands.push({ type: 'startClip', t, includePreRoll });
  const finish = (keep: boolean, reason: FinishReason) =>
    commands.push({ type: 'finishClip', t, keep, reason });

  switch (s.phase) {
    case 'idle':
      if (confirmed) {
        start(settings.preRollEnabled);
        s.clipStart = t - (settings.preRollEnabled ? settings.preRollMs : 0);
        s.candidates = [];
        s.phase = 'recording';
      }
      break;
    case 'tail':
      if (confirmed) {
        finish(true, 'new_bag');
        start(false);
        s.clipStart = t;
        s.tailEnd = null;
        s.phase = 'recording';
      } else if (t >= Math.min(s.tailEnd!, s.clipStart! + settings.maxClipLengthMs)) {
        finish(true, 'new_bag');
        s.clipStart = null;
        s.tailEnd = null;
        s.phase = 'idle';
      }
      break;
    case 'recording':
    case 'deciding':
      if (s.phase === 'recording') {
        if (t - s.clipStart! >= settings.maxClipLengthMs) {
          // Keep a capped clip only if a new bag (not in the snapshot) was seen during it, even
          // briefly: a bag put down just before the cap must not lose the clip showing it.
          // Without one it is a long visit with nothing left (user, 2026-12-04). Cost: a
          // detector that flickers on clutter keeps such clips.
          const newBagSeen = s.candidates.some((c) => c.lastSeen >= s.clipStart!);
          finish(newBagSeen, 'max_length');
          if (persons.length === 0 && t - s.lastPersonT! > TRACK_GAP_MS) {
            // Everyone already left: no back-to-back clip with nobody in it.
            // Cost: with pre-roll off at ≤ 1 fps, a person missed for > 1 s at
            // the cap leaves a short recording hole until re-confirmed.
            s.candidates = [];
            s.clipStart = null;
            s.phase = 'idle';
          } else {
            start(false);
            s.clipStart = t;
          }
          break;
        }
        if (persons.length > 0 || t - s.lastPersonT! < settings.personExitMs) break;
        s.phase = 'deciding';
        s.decideStart = t;
      }
      decide(s, t, gap, settings, finish);
      break;
  }
  return { state: s, commands };
}

function decide(
  s: EngineState,
  t: number,
  gap: number,
  settings: Settings,
  finish: (keep: boolean, reason: 'no_new_bag') => void,
): void {
  // Only bags seen after everyone left count as left behind (not carried away).
  // Cost: at slow frame rates (gap ≥ personExitMs), a deposit missed on every
  // frame of the exit window is discarded. Keep personExitMs ≥ a few frames.
  const present = s.candidates.filter((c) => t - c.lastSeen <= gap && c.lastSeen > s.lastPersonT!);
  const lastBagSeen = Math.max(-Infinity, ...s.candidates.map((c) => c.lastSeen));
  const keep = (bags: typeof present) => {
    s.snapshot = [...s.snapshot, ...bags];
    s.candidates = [];
    s.tailEnd = t + settings.tailMs;
    s.decideStart = null;
    s.phase = 'tail';
  };
  if (present.some((c) => c.lastSeen - c.firstSeen >= settings.bagStableMs)) {
    keep(present);
  } else if (t - lastBagSeen >= settings.bagStableMs) {
    // No new bag seen for bagStableMs: a short detector miss doesn't discard.
    s.decideStart = null;
    finish(false, 'no_new_bag');
    s.candidates = [];
    s.clipStart = null;
    s.phase = 'idle';
  } else if (t - s.decideStart! >= 2 * settings.bagStableMs) {
    // A new bag seen on and off but never steadily: bound deciding and keep
    // (missing a depositor is worse than an extra clip). Cost: a detector that
    // flickers on clutter every < bagStableMs turns such visits into kept clips.
    keep(s.candidates.filter((c) => t - c.lastSeen < settings.bagStableMs));
  }
}

/**
 * Stop monitoring. An open clip is kept (never lose the depositor), then the
 * engine resets.
 */
export function stopEngine(state: EngineState, t: number): StepResult {
  if (state.phase === 'idle') return { state: createEngineState(), commands: [] };
  return {
    state: createEngineState(),
    commands: [{ type: 'finishClip', t, keep: true, reason: 'stopped' }],
  };
}
