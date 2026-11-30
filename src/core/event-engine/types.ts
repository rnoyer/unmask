import type { BagTrack } from './tracks';

export type Phase = 'idle' | 'recording' | 'deciding' | 'tail';
export type FinishReason = 'new_bag' | 'no_new_bag' | 'max_length' | 'stopped';

export type EngineCommand =
  | { type: 'startClip'; t: number; includePreRoll: boolean }
  | { type: 'finishClip'; t: number; keep: boolean; reason: FinishReason };

export type EngineState = {
  phase: Phase;
  /** Timestamp of the last accepted frame. */
  lastT: number | null;
  /** Start of the current continuous run of persons in the area. */
  personRunStart: number | null;
  lastPersonT: number | null;
  /** Bags in the area before the current visit (frozen while someone is there). */
  snapshot: BagTrack[];
  /** Bags seen during the clip that are not in the snapshot. */
  candidates: BagTrack[];
  /** Clip start time, pre-roll included. */
  clipStart: number | null;
  tailEnd: number | null;
  /** When the current decision started (bounds how long deciding may last). */
  decideStart: number | null;
};

export type StepResult = { state: EngineState; commands: EngineCommand[] };

