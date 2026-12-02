import { NativeModule, requireNativeModule } from 'expo';

import {
  Accelerator,
  CameraSpikeResult,
  InferenceBenchmarkResult,
  SustainedInferenceResult,
  DeviceInfo,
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
}

export default requireNativeModule<UnmaskPipelineModule>('UnmaskPipeline');
