import assert from 'node:assert/strict';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

import { copyDashboard } from './build-dashboard.mjs';

function tempDist() {
  const root = mkdtempSync(join(tmpdir(), 'unmask-dash-'));
  const dist = join(root, 'dist');
  mkdirSync(join(dist, 'models'), { recursive: true });
  mkdirSync(join(dist, 'ort'), { recursive: true });
  mkdirSync(join(dist, '_expo', 'static', 'js'), { recursive: true });
  writeFileSync(join(dist, 'index.html'), 'index');
  writeFileSync(join(dist, 'live.html'), 'live');
  writeFileSync(join(dist, '_expo', 'static', 'js', 'a.js'), 'js');
  writeFileSync(join(dist, 'models', 'x.onnx'), 'model');
  writeFileSync(join(dist, 'ort', 'y.wasm'), 'wasm');
  return { root, dist, dest: join(root, 'assets', 'dashboard') };
}

test('copies the export without web-test-mode files', () => {
  const { dist, dest } = tempDist();
  copyDashboard(dist, dest);
  assert.equal(readFileSync(join(dest, 'index.html'), 'utf8'), 'index');
  assert.equal(readFileSync(join(dest, 'live.html'), 'utf8'), 'live');
  assert.ok(existsSync(join(dest, '_expo', 'static', 'js', 'a.js')));
  assert.ok(!existsSync(join(dest, 'models')));
  assert.ok(!existsSync(join(dest, 'ort')));
});

test('replaces a previous copy', () => {
  const { dist, dest } = tempDist();
  mkdirSync(dest, { recursive: true });
  writeFileSync(join(dest, 'stale.html'), 'old');
  copyDashboard(dist, dest);
  assert.ok(!existsSync(join(dest, 'stale.html')));
});

test('fails without dist/index.html', () => {
  const { root } = tempDist();
  assert.throws(() => copyDashboard(join(root, 'nope'), join(root, 'out')), /index\.html/);
});
