import { useCallback, useEffect, useRef, useState } from 'react';

import type { NativeDetectionsEvent } from '../../modules/unmask-pipeline/src/UnmaskPipeline.types';
import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule';
import type { PipelineStatus } from '../core/api/types';
import { DEFAULT_SETTINGS, type Settings } from '../core/settings';
import { createEngineRunner } from './engine-runner';
import { nativePipeline } from './native';
import { handleSettingsRequest, loadSettings } from './settings-bridge';

type Runner = ReturnType<typeof createEngineRunner>;

const readStatus = () => JSON.parse(UnmaskPipeline.getStatusJson()) as PipelineStatus;

/**
 * Wires the native pipeline to the JS event engine (Android): settings load + PUT round trip,
 * detections → engine → clip commands, status events. Start/stop control the foreground service.
 */
export function useMonitoring() {
  const settings = useRef<Settings>(DEFAULT_SETTINGS);
  const runner = useRef<Runner | null>(null);
  const lastT = useRef(0);
  const [status, setStatus] = useState<PipelineStatus | null>(readStatus);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    settings.current = loadSettings(nativePipeline);
    const subs = [
      UnmaskPipeline.addListener('onDetections', (e: NativeDetectionsEvent) => {
        lastT.current = e.t;
        runner.current?.onDetections(e);
      }),
      UnmaskPipeline.addListener('onSettingsRequest', (e) => {
        settings.current = handleSettingsRequest(nativePipeline, settings.current, e);
      }),
      UnmaskPipeline.addListener('onStatus', (e) => setStatus(e as unknown as PipelineStatus)),
    ];
    return () => subs.forEach((s) => s.remove());
  }, []);

  const start = useCallback(async () => {
    setError(null);
    try {
      const { granted } = await UnmaskPipeline.requestPermissions();
      if (!granted) throw new Error('Camera and microphone permissions are required.');
      runner.current = createEngineRunner(nativePipeline, () => settings.current);
      await UnmaskPipeline.start();
      setRunning(true);
    } catch (e) {
      runner.current = null;
      setError(e instanceof Error ? e.message : String(e));
    }
  }, []);

  const stop = useCallback(async () => {
    // Finish a recording clip as "stopped" before the pipeline goes away.
    runner.current?.stop(lastT.current + 1);
    runner.current = null;
    await UnmaskPipeline.stop();
    setRunning(false);
    setStatus(readStatus());
  }, []);

  return { status, running, error, start, stop };
}
