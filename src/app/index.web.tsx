import { StyleSheet, Text, View } from 'react-native';

// Web home. The dashboard + web test mode replace this (dashboard plan); the native pipeline
// does not exist on web.
export default function HomeScreen() {
  return (
    <View style={styles.container}>
      <Text style={styles.title}>Unmask</Text>
      <Text>The dashboard is not built yet.</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 16 },
  title: { fontSize: 32, fontWeight: '600' },
});
