import { createEngineState, stepEngine, stopEngine } from '../core/event-engine';
import type { EngineCommand, EngineState, Phase } from '../core/event-engine/types';
import type { Settings } from '../core/settings';
import { CLASS_NAMES, type Detection, type DetectionClass, type DetectionFrame } from '../core/types';
import type { NativeDetectionsEvent, PipelineNative } from './native';

const isFiniteNumber = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);

/** Native event → engine frame; null if the event is malformed. Bad detections are dropped. */
function toFrame(e: NativeDetectionsEvent | null | undefined): DetectionFrame | null {
  if (!e || !isFiniteNumber(e.t) || !Array.isArray(e.detections)) return null;
  const detections: Detection[] = [];
  for (const d of e.detections) {
    if (!d || !(CLASS_NAMES as readonly string[]).includes(d.cls)) continue;
    if (![d.score, d.x1, d.y1, d.x2, d.y2].every(isFiniteNumber)) continue;
    detections.push({ cls: d.cls as DetectionClass, score: d.score, box: { x1: d.x1, y1: d.y1, x2: d.x2, y2: d.y2 } });
  }
  return { t: e.t, detections };
}

/**
 * Runs the event engine (plan 1) on native detection events: executes its clip commands on the
 * native side, in order, and reports the phase whenever it changes. Never throws on a bad event.
 */
export function createEngineRunner(native: PipelineNative, getSettings: () => Settings) {
  let state: EngineState = createEngineState();
  let reported: Phase = state.phase;

  // A native call fails when the pipeline is gone (e.g. the system killed the service): log it and
  // go on, so the engine and the Stop path keep working (review #5).
  const safely = (what: string, call: () => void) => {
    try {
      call();
    } catch (e) {
      console.warn(`[engine-runner] ${what} failed: ${String(e)}`);
    }
  };
  const execute = (commands: EngineCommand[]) => {
    for (const c of commands) {
      if (c.type === 'startClip') safely('startClip', () => native.startClip(c.includePreRoll));
      else safely('finishClip', () => native.finishClip(c.keep, c.reason));
    }
  };
  const reportPhase = (t: number) => {
    if (state.phase === reported) return;
    reported = state.phase;
    safely('reportEnginePhase', () => native.reportEnginePhase(state.phase, t));
  };

  return {
    onDetections(e: NativeDetectionsEvent) {
      const frame = toFrame(e);
      if (!frame) return;
      const r = stepEngine(state, frame, getSettings());
      state = r.state;
      execute(r.commands);
      reportPhase(frame.t);
    },
    stop(t: number) {
      const r = stopEngine(state, t);
      state = r.state;
      execute(r.commands);
      reportPhase(t);
    },
    /**
     * Camera switch: finish an open clip as "stopped" (a no-op natively if native already closed
     * it), report idle, and go on with a fresh engine (its snapshot belongs to the old camera).
     */
    restart(t: number) {
      this.stop(t);
    },
  };
}
