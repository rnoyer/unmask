import { anchorPoint, pointInBox } from '../geometry';
import type { Settings } from '../settings';
import type { Box, DetectionFrame } from '../types';
import { SNAPSHOT_FORGET_MS, TRACK_GAP_MS } from './constants';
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
  };
}

/**
 * Advance the "bag deposited" state machine by one detection frame
 * (architecture §5). Pure: the input state is never mutated. Frames whose
 * timestamp is not after the last accepted one are ignored.
 */
export function stepEngine(prev: EngineState, frame: DetectionFrame, settings: Settings): StepResult {
  const { t } = frame;
  if (prev.lastT !== null && t <= prev.lastT) return { state: prev, commands: [] };

  const s: EngineState = { ...prev, lastT: t };
  const commands: EngineCommand[] = [];
  const persons: Box[] = [];
  const bags: Box[] = [];
  for (const d of frame.detections) {
    if (!pointInBox(anchorPoint(d.box), settings.area)) continue;
    (d.cls === 'person' ? persons : bags).push(d.box);
  }
  const thr = settings.iouThreshold;
  const clipOpen = s.phase === 'recording' || s.phase === 'deciding';

  // 1. Observations
  if (persons.length > 0) {
    if (s.personRunStart === null || s.lastPersonT === null || t - s.lastPersonT > TRACK_GAP_MS) {
      s.personRunStart = t;
    }
    s.lastPersonT = t;
  }
  const frozen = clipOpen || (s.lastPersonT !== null && t - s.lastPersonT <= TRACK_GAP_MS);
  if (!frozen) s.snapshot = pruneTracks(updateTracks(s.snapshot, bags, t, thr), t, SNAPSHOT_FORGET_MS);
  if (clipOpen) {
    const newBags = bags.filter((box) => !matchesAny(box, s.snapshot, thr));
    s.candidates = updateTracks(s.candidates, newBags, t, thr);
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
          finish(true, 'max_length');
          start(false);
          s.clipStart = t;
          break;
        }
        if (t - s.lastPersonT! < settings.personExitMs) break;
        s.phase = 'deciding';
      }
      decide(s, t, settings, finish);
      break;
  }
  return { state: s, commands };
}

function decide(
  s: EngineState,
  t: number,
  settings: Settings,
  finish: (keep: boolean, reason: 'no_new_bag') => void,
): void {
  const present = s.candidates.filter((c) => t - c.lastSeen <= TRACK_GAP_MS);
  if (present.some((c) => c.lastSeen - c.firstSeen >= settings.bagStableMs)) {
    s.snapshot = [...s.snapshot, ...present];
    s.candidates = [];
    s.tailEnd = t + settings.tailMs;
    s.phase = 'tail';
  } else if (present.length === 0) {
    finish(false, 'no_new_bag');
    s.candidates = [];
    s.clipStart = null;
    s.phase = 'idle';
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
