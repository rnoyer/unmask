import { DEFAULT_SETTINGS } from '../core/settings';
import { handleSettingsRequest, loadSettings, needsPipelineRestart } from './settings-bridge';
import { FakeNative } from './testing/fake-native';

const response = (native: FakeNative) => JSON.parse(native.callsOf('resolveSettingsRequest')[0][2] as string);

test('settingsRequestValid', () => {
  const native = new FakeNative();
  const next = handleSettingsRequest(native, DEFAULT_SETTINGS, { requestId: 's1', patchJson: '{"inferenceRate":7}' });
  expect(next.inferenceRate).toBe(7);
  expect(native.callsOf('resolveSettingsRequest')[0][1]).toBe('s1');
  expect(response(native)).toEqual({ ok: true, settings: { ...DEFAULT_SETTINGS, inferenceRate: 7 } });
  expect(native.callsOf('applySettingsJson')).toHaveLength(1);
  expect(JSON.parse(native.callsOf('applySettingsJson')[0][1] as string).inferenceRate).toBe(7);
});

test('settingsRequestInvalid', () => {
  const native = new FakeNative();
  const next = handleSettingsRequest(native, DEFAULT_SETTINGS, { requestId: 's2', patchJson: '{"inferenceRate":99}' });
  expect(next).toBe(DEFAULT_SETTINGS);
  const r = response(native);
  expect(r.ok).toBe(false);
  expect(r.errors.length).toBeGreaterThan(0);
  expect(native.callsOf('applySettingsJson')).toHaveLength(0);
});

test('settingsRequestBadJson', () => {
  const native = new FakeNative();
  handleSettingsRequest(native, DEFAULT_SETTINGS, { requestId: 's3', patchJson: '{' });
  const r = response(native);
  expect(r.ok).toBe(false);
  expect(r.errors[0]).toMatch(/JSON/);
  expect(native.callsOf('applySettingsJson')).toHaveLength(0);
});

test('loadSettingsFirstRun', () => {
  const native = new FakeNative();
  expect(loadSettings(native)).toEqual(DEFAULT_SETTINGS);
  expect(JSON.parse(native.callsOf('applySettingsJson')[0][1] as string)).toEqual(DEFAULT_SETTINGS);
});

test('loadSettingsCorrupt', () => {
  for (const stored of ['{', '{"inferenceRate":99}', '"text"']) {
    const native = new FakeNative(stored);
    expect(loadSettings(native)).toEqual(DEFAULT_SETTINGS);
  }
});

test('loadSettingsPersisted', () => {
  const stored = { ...DEFAULT_SETTINGS, tailMs: 7000 };
  const native = new FakeNative(JSON.stringify(stored));
  expect(loadSettings(native)).toEqual(stored);
});

test('a camera change needs a pipeline restart, other changes do not', () => {
  expect(needsPipelineRestart(DEFAULT_SETTINGS, { ...DEFAULT_SETTINGS, cameraId: '1' })).toBe(true);
  expect(needsPipelineRestart({ ...DEFAULT_SETTINGS, cameraId: '1' }, { ...DEFAULT_SETTINGS, cameraId: null })).toBe(true);
  expect(needsPipelineRestart(DEFAULT_SETTINGS, { ...DEFAULT_SETTINGS, tailMs: 9000 })).toBe(false);
});
