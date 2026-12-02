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
  requestCapturePermissionsAsync(): Promise<PermissionResponse>;
  runCameraSpike(durationS: number): Promise<CameraSpikeResult>;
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
}

export default requireNativeModule<UnmaskPipelineModule>('UnmaskPipeline');
