import { useState } from 'react';
import { ScrollView, StyleSheet, Text } from 'react-native';

import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule';

function readDeviceInfo(): string {
  try {
    return JSON.stringify(UnmaskPipeline.getDeviceInfo(), null, 2);
  } catch (e) {
    return `getDeviceInfo failed: ${String(e)}`;
  }
}

export default function SpikesScreen() {
  const [deviceInfo] = useState(readDeviceInfo);
  return (
    <ScrollView contentContainerStyle={styles.container}>
      <Text style={styles.heading}>getDeviceInfo()</Text>
      <Text selectable style={styles.mono}>
        {deviceInfo}
      </Text>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: { padding: 16, gap: 8 },
  heading: { fontSize: 18, fontWeight: '600' },
  mono: { fontFamily: 'monospace' },
});
