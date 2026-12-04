import { useState } from 'react';
import { Button, ScrollView, StyleSheet, Text, View } from 'react-native';

import type {
  Accelerator,
  InferenceBenchmarkResult,
} from '../../modules/unmask-pipeline/src/UnmaskPipeline.types';
import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule';

// Spike S2 inputs: ml/exports/probe/*.tflite, pushed to <external files>/models/ with adb.
const S2_MODELS = [320, 416].flatMap((imgsz) =>
  ['', '-w8a32', '-int8'].map((suffix) => ({ file: `probe-${imgsz}${suffix}.tflite`, imgsz })),
);
const S2_ACCELERATORS: Accelerator[] = ['CPU', 'GPU'];
const S2_RUNS = 200;
const S2_SUSTAINED_HZ = 5;
// Spike S4 model: the S2 choice on the A50 (probe-320-w8a32 GPU, see docs/spikes/S2.md).
const S4_MODEL = { file: 'probe-320-w8a32.tflite', imgsz: 320, accelerator: 'GPU' as Accelerator };

function readDeviceInfo(): string {
  try {
    return JSON.stringify(UnmaskPipeline.getDeviceInfo(), null, 2);
  } catch (e) {
    return `getDeviceInfo failed: ${String(e)}`;
  }
}

function Spike({ title, run }: { title: string; run: () => Promise<unknown> }) {
  const [output, setOutput] = useState('');
  const [busy, setBusy] = useState(false);
  const onPress = async () => {
    setBusy(true);
    setOutput('running…');
    try {
      setOutput(JSON.stringify(await run(), null, 2));
    } catch (e) {
      setOutput(`failed: ${String(e)}`);
    } finally {
      setBusy(false);
    }
  };
  return (
    <View style={styles.section}>
      <Button title={title} onPress={onPress} disabled={busy} />
      <Text selectable style={styles.mono} testID={`${title}-output`}>
        {output}
      </Text>
    </View>
  );
}

async function runS1() {
  const permission = await UnmaskPipeline.requestCapturePermissionsAsync();
  if (!permission.granted) throw new Error(`permissions not granted (${permission.status})`);
  return UnmaskPipeline.runCameraSpike(10);
}

// Task 8 Step 5: 15 s of capture through a 10 s ring buffer → files/spikes/ring.mp4.
async function runRingClip() {
  const permission = await UnmaskPipeline.requestCapturePermissionsAsync();
  if (!permission.granted) throw new Error(`permissions not granted (${permission.status})`);
  return UnmaskPipeline.runRingClipSpike(15, 10);
}

async function runS2All() {
  const rows: InferenceBenchmarkResult[] = [];
  for (const { file, imgsz } of S2_MODELS) {
    for (const accelerator of S2_ACCELERATORS) {
      rows.push(await UnmaskPipeline.runInferenceBenchmark(file, accelerator, imgsz, S2_RUNS));
    }
  }
  return rows.map((r) =>
    r.error
      ? `${r.file} ${r.accelerator} ERROR ${r.error}`
      : `${r.file} ${r.accelerator} init=${r.initMs?.toFixed(0)} mean=${r.meanMs?.toFixed(1)} p95=${r.p95Ms?.toFixed(1)} out=${r.outputElements}`,
  );
}

function S2Sustained() {
  const [config, setConfig] = useState(0);
  const options = S2_MODELS.flatMap((m) => S2_ACCELERATORS.map((accelerator) => ({ ...m, accelerator })));
  const current = options[config];
  return (
    <View style={styles.section}>
      <Button
        title={`S2 sustained config: ${current.file} ${current.accelerator}`}
        onPress={() => setConfig((config + 1) % options.length)}
      />
      <Spike
        title="S2 sustained start"
        run={async () => {
          UnmaskPipeline.startSustainedInference(current.file, current.accelerator, current.imgsz, S2_SUSTAINED_HZ);
          return `started ${current.file} ${current.accelerator} at ${S2_SUSTAINED_HZ} Hz`;
        }}
      />
      <Spike title="S2 sustained stop" run={async () => UnmaskPipeline.stopSustainedInference()} />
    </View>
  );
}

// Spike S3: ack every heartbeat straight from the listener (no JS timers involved).
let heartbeatSubscription: { remove: () => void } | null = null;

async function startS3() {
  const permission = await UnmaskPipeline.requestCapturePermissionsAsync();
  if (!permission.granted) throw new Error(`permissions not granted (${permission.status})`);
  heartbeatSubscription?.remove();
  heartbeatSubscription = UnmaskPipeline.addListener('onHeartbeat', ({ n }) => UnmaskPipeline.ackHeartbeat(n));
  UnmaskPipeline.startHeartbeat(1000);
  console.log('[S3] heartbeat started');
  return 'heartbeat started (1 s)';
}

async function stopS3() {
  heartbeatSubscription?.remove();
  heartbeatSubscription = null;
  const summary = UnmaskPipeline.stopHeartbeat();
  console.log(`[S3] ${JSON.stringify(summary)}`);
  return summary;
}

async function startS4(encodersAlwaysOn: boolean) {
  const permission = await UnmaskPipeline.requestCapturePermissionsAsync();
  if (!permission.granted) throw new Error(`permissions not granted (${permission.status})`);
  await UnmaskPipeline.startSoak(encodersAlwaysOn, S4_MODEL.file, S4_MODEL.accelerator, S4_MODEL.imgsz);
  console.log(`[S4] soak started encodersAlwaysOn=${encodersAlwaysOn}`);
  return `soak started (encoders ${encodersAlwaysOn ? 'on' : 'off'}, ${S4_MODEL.file} ${S4_MODEL.accelerator})`;
}

async function stopS4() {
  const result = await UnmaskPipeline.stopSoak();
  console.log(`[S4] ${JSON.stringify(result)}`);
  return result;
}

// Task 11 device checklist: drive the monitoring pipeline by hand.
async function pipelineStart() {
  const { granted } = await UnmaskPipeline.requestPermissions();
  if (!granted) throw new Error('camera/microphone permission not granted');
  await UnmaskPipeline.start();
  return JSON.parse(UnmaskPipeline.getStatusJson());
}

export default function SpikesScreen() {
  const [deviceInfo] = useState(readDeviceInfo);
  return (
    <ScrollView contentContainerStyle={styles.container}>
      <Text style={styles.heading}>getDeviceInfo()</Text>
      <Text selectable style={styles.mono}>
        {deviceInfo}
      </Text>
      <Spike title="S1 camera 10 s" run={runS1} />
      <Spike title="Ring clip 15 s" run={runRingClip} />
      <Spike title="S2 benchmark all" run={runS2All} />
      <S2Sustained />
      <Spike title="S3 heartbeat start" run={startS3} />
      <Spike title="S3 heartbeat stop" run={stopS3} />
      <Spike title="S4 soak start encoders on" run={() => startS4(true)} />
      <Spike title="S4 soak start encoders off" run={() => startS4(false)} />
      <Spike title="S4 soak stop" run={stopS4} />
      <Text style={styles.heading}>Pipeline (Task 11)</Text>
      <Spike title="Pipeline start" run={pipelineStart} />
      <Spike title="Pipeline status" run={async () => JSON.parse(UnmaskPipeline.getStatusJson())} />
      <Spike title="Clip start" run={async () => UnmaskPipeline.startClip(true)} />
      <Spike title="Clip keep" run={async () => UnmaskPipeline.finishClip(true, 'new_bag')} />
      <Spike title="Clip discard" run={async () => UnmaskPipeline.finishClip(false, 'no_new_bag')} />
      <Spike title="Pipeline stop" run={async () => UnmaskPipeline.stop()} />
      <Text style={styles.heading}>Cameras</Text>
      <Spike
        title="Probe cameras"
        run={async () => {
          const r = await UnmaskPipeline.probeCameras();
          console.log('[CAMS]', JSON.stringify(r));
          return r;
        }}
      />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  // Room below the last buttons: on 3-button-nav phones (A50) they sat under the navigation bar.
  container: { padding: 16, paddingBottom: 240, gap: 8 },
  heading: { fontSize: 18, fontWeight: '600' },
  section: { gap: 8, marginTop: 16 },
  mono: { fontFamily: 'monospace' },
});
