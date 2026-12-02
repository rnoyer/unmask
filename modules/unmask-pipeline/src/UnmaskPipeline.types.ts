export type CameraHardwareLevel = 'LEGACY' | 'LIMITED' | 'FULL' | 'LEVEL_3' | 'EXTERNAL' | 'UNKNOWN';

export type DeviceInfo = {
  model: string;
  sdkInt: number;
  cameraHardwareLevel: CameraHardwareLevel;
};

// eslint-disable-next-line @typescript-eslint/no-empty-object-type -- events arrive with the pipeline (Task 11)
export type UnmaskPipelineModuleEvents = {};
