import { registerWebModule, NativeModule } from 'expo';

import { UnmaskPipelineModuleEvents } from './UnmaskPipeline.types';

// UnmaskPipelineModule is not available on the web platform.
class UnmaskPipelineModule extends NativeModule<UnmaskPipelineModuleEvents> {}

export default registerWebModule(UnmaskPipelineModule, 'UnmaskPipelineModule');
