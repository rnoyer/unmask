import { DEFAULT_SETTINGS, type Settings } from '../../settings';
import type { Box, Detection, DetectionFrame } from '../../types';
import { createEngineState, stepEngine } from '../engine';
import type { EngineCommand, EngineState, Phase } from '../types';

export const AREA: Box = { x1: 0.2, y1: 0.2, x2: 0.8, y2: 0.8 };
export const SETTINGS: Settings = { ...DEFAULT_SETTINGS, area: AREA };

const det = (cls: Detection['cls'], x1: number, y1: number, x2: number, y2: number): Detection => ({
  cls,
  score: 0.9,
  box: { x1, y1, x2, y2 },
});
/** Anchor (0.5, 0.7), in AREA. */
export const PERSON = det('person', 0.4, 0.3, 0.6, 0.7);
/** Anchor (0.7, 0.6), in AREA, no overlap with PERSON. */
export const PERSON_B = det('person', 0.65, 0.3, 0.75, 0.6);
/** Anchor (0.5, 0.95), outside AREA. */
export const PERSON_OUTSIDE = det('person', 0.4, 0.5, 0.6, 0.95);
/** Anchor (0.5, 0.75), in AREA. */
export const BAG = det('trash_bag', 0.45, 0.65, 0.55, 0.75);
/** Touches the frame bottom (y2 = 1): outside AREA, inside the whole image. */
export const BAG_BOTTOM = det('trash_bag', 0.45, 0.9, 0.55, 1);

/** Inclusive range check. */
export function between(t: number, from: number, to: number): boolean {
  return t >= from && t <= to;
}

/** One frame every `stepMs` from 0 to `endMs`; `at` returning null means no frame. */
export function timeline(endMs: number, at: (t: number) => Detection[] | null, stepMs = 200): DetectionFrame[] {
  const frames: DetectionFrame[] = [];
  for (let t = 0; t <= endMs; t += stepMs) {
    const detections = at(t);
    if (detections !== null) frames.push({ t, detections });
  }
  return frames;
}

export function run(
  frames: DetectionFrame[],
  settings: Settings = SETTINGS,
): { commands: EngineCommand[]; phaseAt(t: number): Phase; state: EngineState } {
  let state = createEngineState();
  const commands: EngineCommand[] = [];
  const phases: { t: number; phase: Phase }[] = [];
  for (const frame of frames) {
    const r = stepEngine(state, frame, settings);
    state = r.state;
    commands.push(...r.commands);
    phases.push({ t: frame.t, phase: state.phase });
  }
  return {
    commands,
    state,
    phaseAt(t) {
      let phase: Phase = 'idle';
      for (const p of phases) if (p.t <= t) phase = p.phase;
      return phase;
    },
  };
}
