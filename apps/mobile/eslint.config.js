// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');
const guards = require('./eslint-guards.cjs');

module.exports = defineConfig([
  expoConfig,
  { ignores: ['dist/*'] },
  { plugins: { acttub: guards } },
  {
    files: ['{app,components,hooks,lib}/**/*.{ts,tsx}'],
    rules: { 'acttub/analytics-boundary': 'error' },
  },
  {
    files: ['{app,components}/**/*.tsx'],
    rules: { 'acttub/screen-reader-hidden': 'error' },
  },
  {
    files: ['{app,components,hooks}/**/*.{ts,tsx}'],
    // 기다리는 조건은 훅을 부르는 화면에서 정한다.
    ignores: ['hooks/use-wait-exit.ts'],
    rules: { 'acttub/ios-swipe-back': 'error' },
  },
  {
    files: ['tests/**/*.test.{mjs,tsx}'],
    rules: { 'acttub/test-style': 'error' },
  },
]);
