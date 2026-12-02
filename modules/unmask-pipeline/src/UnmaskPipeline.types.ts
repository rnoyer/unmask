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
  /** Measured between the first and last frame (start-up excluded). */
  analysisFps: number;
  videoSamples: number;
  videoFps: number;
  audioSamples: number;
};

export type Accelerator = 'CPU' | 'GPU';

/** Spike S2 one-shot result; `error` set when the model failed to load (e.g. GPU init). */
export type InferenceBenchmarkResult = {
  file: string;
  accelerator: Accelerator;
  initMs?: number;
  meanMs?: number;
  p95Ms?: number;
  runs?: number;
  outputElements?: number;
  error?: string;
};

export type SustainedInferenceResult = {
  runs: number;
  meanMs: number;
  p95Ms: number;
  targetHz: number;
  /** Measured between the first and last run. */
  elapsedS: number;
  achievedHz: number;
  tempStartC: number;
  tempEndC: number;
  maxThermalStatus: number;
  error: string | null;
};

/** Spike S4 soak result. cpuPctMean is % of one core. */
export type SoakResult = {
  minutes: number;
  encodersAlwaysOn: boolean;
  tempStartC: number;
  tempEndC: number;
  tempMaxC: number;
  batteryStartPct: number;
  batteryEndPct: number;
  cpuPctMean: number;
  inferences: number;
  inferenceHz: number;
  analysisFrames: number;
  videoSamples: number;
  audioSamples: number;
  error: string | null;
};

/** Spike S3 heartbeat; `sentAt` is SystemClock.elapsedRealtime() ms. */
export type HeartbeatEvent = { n: number; sentAt: number };

export type HeartbeatSummary = {
  sent: number;
  acked: number;
  maxLatencyMs: number;
  /** Why the foreground service failed to start, if it did. */
  serviceError: string | null;
};

export type UnmaskPipelineModuleEvents = {
  onHeartbeat: (event: HeartbeatEvent) => void;
};
