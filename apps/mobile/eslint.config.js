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
    files: ['{app,components,hooks,lib}/**/*.{ts,tsx}', 'tests/**/*.{mjs,ts,tsx}'],
    // 일이 일어난 때를 보는 사람의 시계로 적거나, 그 사람의 하루에 맞춰 알리고 숨기는 파일이다.
    ignores: ['lib/{time-label,archive-format,marketing-consent,notifications,poster}.ts', 'lib/reading/script-cards.ts'],
    rules: { 'acttub/device-date': 'error' },
  },
  {
    files: ['tests/**/*.test.{mjs,tsx}'],
    rules: { 'acttub/test-style': 'error' },
  },
]);
