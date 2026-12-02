import { NativeModule, requireNativeModule } from 'expo';

import {
  CameraSpikeResult,
  DeviceInfo,
  PermissionResponse,
  UnmaskPipelineModuleEvents,
} from './UnmaskPipeline.types';

declare class UnmaskPipelineModule extends NativeModule<UnmaskPipelineModuleEvents> {
  getDeviceInfo(): DeviceInfo;
  requestCapturePermissionsAsync(): Promise<PermissionResponse>;
  runCameraSpike(durationS: number): Promise<CameraSpikeResult>;
}

export default requireNativeModule<UnmaskPipelineModule>('UnmaskPipeline');
