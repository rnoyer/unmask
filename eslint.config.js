// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');

module.exports = defineConfig([
  expoConfig,
  {
    ignores: ['dist/*'],
  },
  {
    files: ['src/core/**'],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          patterns: [
            {
              group: ['react', 'react/*', 'react-dom', 'react-dom/*', 'react-native', 'react-native-*', 'expo', 'expo-*', '@expo/*'],
              message: 'src/core must stay platform-free: no react, react-native or expo imports.',
            },
          ],
        },
      ],
    },
  },
]);
