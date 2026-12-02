export type CameraHardwareLevel = 'LEGACY' | 'LIMITED' | 'FULL' | 'LEVEL_3' | 'EXTERNAL' | 'UNKNOWN';

export type DeviceInfo = {
  model: string;
  sdkInt: number;
  cameraHardwareLevel: CameraHardwareLevel;
};

export type PermissionResponse = {
  status: 'granted' | 'denied' | 'undetermined';
  granted: boolean;
  canAskAgain: boolean;
  expires: 'never' | number;
};

/** Spike S1 result (native plan Task 2). */
export type CameraSpikeResult = {
  file: string;
  width: number;
  height: number;
  rotationDegrees: number;
  analysisFrames: number;
  analysisWidth: number;
  analysisHeight: number;
  analysisFps: number;
  videoSamples: number;
  videoFps: number;
  audioSamples: number;
};

// eslint-disable-next-line @typescript-eslint/no-empty-object-type -- events arrive with the pipeline (Task 11)
export type UnmaskPipelineModuleEvents = {};
