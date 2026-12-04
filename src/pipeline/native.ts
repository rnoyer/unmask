import type { NativeDetectionsEvent } from '../../modules/unmask-pipeline/src/UnmaskPipeline.types';
import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule';
import type { FinishReason, Phase } from '../core/event-engine/types';

export type { NativeDetectionsEvent };

/** The part of the native bridge (native plan Task 11) the engine runner and settings use. */
export interface PipelineNative {
  startClip(pre: boolean): void;
  finishClip(keep: boolean, reason: FinishReason): void;
  reportEnginePhase(phase: Phase, t: number): void;
  getSettingsJson(): string | null;
  applySettingsJson(json: string): void;
  resolveSettingsRequest(id: string, json: string): void;
  addListener(ev: string, fn: (e: any) => void): { remove(): void };
}

/** The real bridge. Only import this on Android (it loads the native module). */
export const nativePipeline: PipelineNative = {
  startClip: (pre) => UnmaskPipeline.startClip(pre),
  finishClip: (keep, reason) => UnmaskPipeline.finishClip(keep, reason),
  reportEnginePhase: (phase, t) => UnmaskPipeline.reportEnginePhase(phase, t),
  getSettingsJson: () => UnmaskPipeline.getSettingsJson(),
  applySettingsJson: (json) => UnmaskPipeline.applySettingsJson(json),
  resolveSettingsRequest: (id, json) => UnmaskPipeline.resolveSettingsRequest(id, json),
  addListener: (ev, fn) => UnmaskPipeline.addListener(ev as never, fn as never),
};
