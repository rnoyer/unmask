import * as Brightness from 'expo-brightness';
import { useKeepAwake } from 'expo-keep-awake';
import * as Network from 'expo-network';
import { Link } from 'expo-router';
import { useEffect, useState } from 'react';
import { Button, StyleSheet, Text, View } from 'react-native';

import { useMonitoring } from '../pipeline/use-monitoring';

function KeepAwake() {
  useKeepAwake('monitoring');
  return null;
}

const fmt = (v: number | null | undefined, digits = 1) => (typeof v === 'number' ? v.toFixed(digits) : '—');

/** Phone screen (spec §6.4): status, dashboard URL, start/stop, keep-awake, dim. */
export function MonitoringScreen() {
  const { status, running, error, start, stop } = useMonitoring();
  const [ip, setIp] = useState<string | null>(null);
  const [dimmed, setDimmed] = useState(false);

  useEffect(() => {
    Network.getIpAddressAsync().then(setIp, () => setIp(null));
  }, [running]);

  const toggleDim = async () => {
    if (dimmed) await Brightness.restoreSystemBrightnessAsync();
    else await Brightness.setBrightnessAsync(0.05);
    setDimmed(!dimmed);
  };

  return (
    <View style={styles.container}>
      {running && <KeepAwake />}
      <Text style={styles.title}>Unmask</Text>
      <Text style={styles.big}>
        {status?.state ?? 'stopped'}
        {status?.phase ? ` · ${status.phase}` : ''}
      </Text>
      <Text>
        {fmt(status?.fps)} fps · inference {fmt(status?.inferenceMs, 0)} ms · {fmt(status?.batteryTempC)} °C
      </Text>
      {status?.storageWarning ? <Text style={styles.warn}>Storage low: oldest clips are being deleted</Text> : null}
      {running && ip && ip !== '0.0.0.0' ? <Text selectable style={styles.url}>http://{ip}:8080</Text> : null}
      {error || status?.error ? <Text style={styles.warn}>{error ?? status?.error}</Text> : null}
      <View style={styles.row}>
        {running ? <Button title="Stop" onPress={stop} /> : <Button title="Start" onPress={start} />}
        <Button title={dimmed ? 'Undim' : 'Dim screen'} onPress={toggleDim} />
      </View>
      <Link href="/spikes" style={styles.link}>
        Spikes
      </Link>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 12, padding: 24 },
  title: { fontSize: 32, fontWeight: '600' },
  big: { fontSize: 22 },
  url: { fontSize: 20, fontFamily: 'monospace' },
  warn: { color: '#b91c1c', textAlign: 'center' },
  row: { flexDirection: 'row', gap: 16 },
  link: { fontSize: 16, color: '#2563eb' },
});
