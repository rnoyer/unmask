import { NativeModule, requireNativeModule } from 'expo';

import {
  Accelerator,
  CameraSpikeResult,
  InferenceBenchmarkResult,
  SoakResult,
  SustainedInferenceResult,
  DeviceInfo,
  HeartbeatSummary,
  PermissionResponse,
  UnmaskPipelineModuleEvents,
} from './UnmaskPipeline.types';

declare class UnmaskPipelineModule extends NativeModule<UnmaskPipelineModuleEvents> {
  getDeviceInfo(): DeviceInfo;
  /** Spike: which camera ids this app can read and open (stop the pipeline first). */
  probeCameras(): Promise<Record<string, unknown>[]>;
  requestCapturePermissionsAsync(): Promise<PermissionResponse>;
  runCameraSpike(durationS: number): Promise<CameraSpikeResult>;
  /** Task 8 Step 5: capture via the ring buffer, write its snapshot with Mp4ClipWriter (files/spikes/ring.mp4). */
  runRingClipSpike(durationS: number, ringS: number): Promise<CameraSpikeResult>;
  runInferenceBenchmark(
    file: string,
    accelerator: Accelerator,
    inputSize: number,
    runs: number,
  ): Promise<InferenceBenchmarkResult>;
  startSustainedInference(file: string, accelerator: Accelerator, inputSize: number, hz: number): void;
  stopSustainedInference(): SustainedInferenceResult;
  startHeartbeat(intervalMs: number): void;
  ackHeartbeat(n: number): void;
  stopHeartbeat(): HeartbeatSummary;
  startSoak(encodersAlwaysOn: boolean, model: string, accelerator: Accelerator, inputSize: number): Promise<void>;
  stopSoak(): Promise<SoakResult>;

  // Monitoring pipeline (native plan Task 11).
  /** Camera + microphone decide `granted`; notifications are asked for but optional. */
  requestPermissions(): Promise<{ granted: boolean }>;
  /** Starts PipelineService: camera, detection, encoders, LAN server on :8080. */
  start(): Promise<void>;
  stop(): Promise<void>;
  startClip(includePreRoll: boolean): void;
  finishClip(keep: boolean, reason: string): void;
  getSettingsJson(): string | null;
  applySettingsJson(json: string): void;
  resolveSettingsRequest(requestId: string, responseJson: string): void;
  reportEnginePhase(phase: string, t: number): void;
  getStatusJson(): string;
}

export default requireNativeModule<UnmaskPipelineModule>('UnmaskPipeline');
