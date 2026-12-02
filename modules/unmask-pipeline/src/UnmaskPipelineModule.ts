import { NativeModule, requireNativeModule } from 'expo';

import { DeviceInfo, UnmaskPipelineModuleEvents } from './UnmaskPipeline.types';

declare class UnmaskPipelineModule extends NativeModule<UnmaskPipelineModuleEvents> {
  getDeviceInfo(): DeviceInfo;
}

export default requireNativeModule<UnmaskPipelineModule>('UnmaskPipeline');
