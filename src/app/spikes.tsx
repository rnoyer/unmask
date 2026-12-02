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

export default function SpikesScreen() {
  const [deviceInfo] = useState(readDeviceInfo);
  return (
    <ScrollView contentContainerStyle={styles.container}>
      <Text style={styles.heading}>getDeviceInfo()</Text>
      <Text selectable style={styles.mono}>
        {deviceInfo}
      </Text>
      <Spike title="S1 camera 10 s" run={runS1} />
      <Spike title="S2 benchmark all" run={runS2All} />
      <S2Sustained />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { padding: 16, gap: 8 },
  heading: { fontSize: 18, fontWeight: '600' },
  section: { gap: 8, marginTop: 16 },
  mono: { fontFamily: 'monospace' },
});
