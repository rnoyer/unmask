// Copies the static web export (dist/) into the native module's APK assets, where the phone's
// LAN server serves it (spec §6.1/§6.4). models/ and ort/ are web-test-mode files (onnxruntime-web
// and the .onnx model) and stay out of the APK.
// Usage: npm run build:dashboard  (expo export -p web && node scripts/build-dashboard.mjs)
import { cpSync, existsSync, rmSync } from 'node:fs';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const EXCLUDED = new Set(['models', 'ort']);

export function copyDashboard(dist, dest) {
  if (!existsSync(join(dist, 'index.html'))) {
    throw new Error(`${join(dist, 'index.html')} is missing: run "expo export -p web" first`);
  }
  rmSync(dest, { recursive: true, force: true });
  cpSync(dist, dest, {
    recursive: true,
    filter: (src) => {
      const top = relative(dist, src).split(sep)[0];
      return !EXCLUDED.has(top);
    },
  });
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const root = join(dirname(fileURLToPath(import.meta.url)), '..');
  const dist = process.argv[2] ?? join(root, 'dist');
  const dest = process.argv[3] ?? join(root, 'modules/unmask-pipeline/android/src/main/assets/dashboard');
  try {
    copyDashboard(dist, dest);
    console.log(`dashboard copied to ${dest}`);
  } catch (e) {
    console.error(e.message);
    process.exit(1);
  }
}
