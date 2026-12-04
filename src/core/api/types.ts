// JSON contract of the phone's LAN API (docs/architecture.md §6.3.1).
import type { FinishReason, Phase } from '../event-engine/types';
import type { Box, DetectionClass } from '../types';

export type PipelineState = 'stopped' | 'running' | 'error';

/** `GET /api/status`, the WS `status` frame, and the native `onStatus` event. */
export type PipelineStatus = {
  state: PipelineState;
  phase: Phase | null;
  fps: number;
  inferenceMs: number;
  batteryTempC: number | null;
  thermalStatus: number | null;
  freeBytes: number;
  storageWarning: boolean;
  preRollActive: boolean;
  uptimeS: number;
  error?: string;
};

/** `GET /api/clips` entries, newest first. */
export type ClipInfo = {
  id: string;
  startedAt: number;
  durationMs: number;
  sizeBytes: number;
  reason: FinishReason;
  thumbnailUrl: string;
};

/** `WS /ws` text frames. */
export type LiveMessage =
  | {
      type: 'detections';
      t: number;
      frameWidth: number;
      frameHeight: number;
      detections: { cls: DetectionClass; score: number; box: Box }[];
    }
  | { type: 'engine'; t: number; phase: Phase }
  | ({ type: 'status' } & PipelineStatus);
