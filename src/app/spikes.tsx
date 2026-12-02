import { useState } from 'react';
import { Button, ScrollView, StyleSheet, Text, View } from 'react-native';

import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule';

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

export default function SpikesScreen() {
  const [deviceInfo] = useState(readDeviceInfo);
  return (
    <ScrollView contentContainerStyle={styles.container}>
      <Text style={styles.heading}>getDeviceInfo()</Text>
      <Text selectable style={styles.mono}>
        {deviceInfo}
      </Text>
      <Spike title="S1 camera 10 s" run={runS1} />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { padding: 16, gap: 8 },
  heading: { fontSize: 18, fontWeight: '600' },
  section: { gap: 8, marginTop: 16 },
  mono: { fontFamily: 'monospace' },
});
