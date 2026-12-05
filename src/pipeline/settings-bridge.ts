import { DEFAULT_SETTINGS, applySettingsPatch, parseSettings, type Settings } from '../core/settings';
import type { PipelineNative } from './native';

/** Persisted settings if valid, else DEFAULT_SETTINGS; the result is applied to the native side. */
export function loadSettings(native: PipelineNative): Settings {
  let settings = DEFAULT_SETTINGS;
  const stored = native.getSettingsJson();
  if (stored !== null) {
    try {
      const r = parseSettings(JSON.parse(stored));
      if (r.ok) settings = r.value;
    } catch {
      // corrupt JSON → defaults
    }
  }
  native.applySettingsJson(JSON.stringify(settings));
  return settings;
}

/**
 * Answers a `PUT /api/settings` forwarded by native (`onSettingsRequest`): validates the patch
 * with the shared schema, answers, and on success persists/applies it. Returns the new settings.
 */
export function handleSettingsRequest(
  native: PipelineNative,
  current: Settings,
  e: { requestId: string; patchJson: string },
): Settings {
  let patch: unknown;
  try {
    patch = JSON.parse(e.patchJson);
  } catch {
    native.resolveSettingsRequest(e.requestId, JSON.stringify({ ok: false, errors: ['(root): body is not valid JSON'] }));
    return current;
  }
  const r = applySettingsPatch(current, patch);
  if (!r.ok) {
    native.resolveSettingsRequest(e.requestId, JSON.stringify({ ok: false, errors: r.errors }));
    return current;
  }
  native.resolveSettingsRequest(e.requestId, JSON.stringify({ ok: true, settings: r.value }));
  native.applySettingsJson(JSON.stringify(r.value));
  return r.value;
}

/**
 * Native switches the camera itself (the open clip is kept as "stopped"); the JS engine must
 * then start over, idle.
 */
export const cameraChanged = (prev: Settings, next: Settings) => prev.cameraId !== next.cameraId;
