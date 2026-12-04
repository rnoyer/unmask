import { DEFAULT_SETTINGS, applySettingsPatch, parseSettings } from './index';

test('defaults match spec', () =>
  expect(DEFAULT_SETTINGS).toMatchObject({
    area: { x1: 0, y1: 0, x2: 1, y2: 1 },
    personConfirmMs: 1000,
    personExitMs: 2000,
    bagStableMs: 2000,
    tailMs: 5000,
    maxClipLengthMs: 60000,
    preRollEnabled: true,
    preRollMs: 10000,
    iouThreshold: 0.3,
    inferenceRate: 5,
  }));

test('parse accepts defaults', () =>
  expect(parseSettings(DEFAULT_SETTINGS)).toEqual({ ok: true, value: DEFAULT_SETTINGS }));

test('patch merges partial input', () => {
  const r = applySettingsPatch(DEFAULT_SETTINGS, { tailMs: 8000, minScore: { person: 0.6 } });
  expect(r.ok && r.value.tailMs).toBe(8000);
  expect(r.ok && r.value.minScore).toEqual({ person: 0.6, trash_bag: 0.4 });
});

test.each([
  [{ tailMs: '5000' }, 'tailMs'],
  [{ bagStableMs: -1 }, 'bagStableMs'],
  [{ area: { x1: 0, y1: 0, x2: 1.2, y2: 1 } }, 'area'],
  [{ area: { x1: 0.5, y1: 0, x2: 0.5, y2: 1 } }, 'area'], // zero width
  [{ area: { x1: 0, y1: 0, x2: 1 } }, 'area'], // missing y2
  [{ tailMS: 5000 }, 'tailMS'], // unknown key (typo)
  [{ maxClipLengthMs: 10000, preRollMs: 10000 }, 'maxClipLengthMs'],
  // a normal visit's decision must fit in the cap: pre-roll + confirm + exit + bagStable
  [{ maxClipLengthMs: 15000, bagStableMs: 30000 }, 'maxClipLengthMs'],
  [{ maxClipLengthMs: 15000 }, 'maxClipLengthMs'], // 10000 + 1000 + 2000 + 2000 = 15000
])('patch %j is rejected, error mentions %s', (patch, path) => {
  const r = applySettingsPatch(DEFAULT_SETTINGS, patch);
  expect(r.ok).toBe(false);
  expect(!r.ok && r.errors.join('\n')).toContain(path);
});

test('non-object patch rejected', () => expect(applySettingsPatch(DEFAULT_SETTINGS, 42).ok).toBe(false));

test('rejected patch leaves current untouched', () => {
  const current = structuredClone(DEFAULT_SETTINGS);
  applySettingsPatch(current, { tailMs: -5 });
  expect(current).toEqual(DEFAULT_SETTINGS);
});

test('cap just above pre-roll + confirm + exit + bagStable is accepted', () =>
  expect(applySettingsPatch(DEFAULT_SETTINGS, { maxClipLengthMs: 15001 }).ok).toBe(true));

test('__proto__ key in a patch is reported by name', () => {
  const r = applySettingsPatch(DEFAULT_SETTINGS, JSON.parse('{"__proto__":{"x":1}}'));
  expect(r.ok).toBe(false);
  expect(!r.ok && r.errors.join('\n')).toContain('__proto__');
});

test('nested __proto__ key in a patch is reported by name', () => {
  const r = applySettingsPatch(DEFAULT_SETTINGS, JSON.parse('{"minScore":{"__proto__":{"x":1}}}'));
  expect(r.ok).toBe(false);
  expect(!r.ok && r.errors.join('\n')).toContain('__proto__');
});

test('cameraId defaults to null (the phone default back camera) when missing', () => {
  // Settings persisted before cameraId existed must still load.
  const { cameraId: _omit, ...old } = DEFAULT_SETTINGS;
  const r = parseSettings(old);
  expect(r.ok && r.value.cameraId).toBeNull();
});

test('cameraId accepts a camera id string or null', () => {
  for (const cameraId of ['0', '1', '52', null]) {
    const r = applySettingsPatch(DEFAULT_SETTINGS, { cameraId });
    expect(r.ok && r.value.cameraId).toBe(cameraId);
  }
});

test('cameraId rejects junk', () => {
  for (const cameraId of ['', 'x'.repeat(33), '../0', 3]) {
    const r = applySettingsPatch(DEFAULT_SETTINGS, { cameraId });
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.errors[0]).toMatch(/^cameraId: /);
  }
});
