import assert from 'node:assert/strict';
import { test } from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

const state = { files: new Set(), ledger: [], fail: false };
globalThis.__shareNative = state;

stubModules({
  expo: 'export const requireOptionalNativeModule = () => null;',
  'expo-clipboard': 'export const setStringAsync = async () => undefined;',
  'expo-media-library/legacy': 'export {};',
  'react-native': 'export const Linking = {}; export const Platform = { OS: "ios" }; export const Share = {};',
  'react-native-share': 'export default {}; export const Social = {};',
  'expo-file-system': `const s = globalThis.__shareNative;
    export class File {
      constructor(dir, name) { this.uri = name === undefined ? String(dir) : dir + '/' + name; }
      get name() { return this.uri.slice(this.uri.lastIndexOf('/') + 1); }
      delete() { s.files.delete(this.uri); }
      static async downloadFileAsync(url, target) { if (s.fail) throw new Error('net'); s.files.add(target.uri); return { uri: target.uri, size: 10 }; }
    }
    export class Directory { list() { return [...s.files].map(uri => new File(uri)); } }
    export const Paths = { cache: 'file:///cache' };`,
  '@/lib/account-files': 'export const trackTemporaryDeviceFile = async uri => { globalThis.__shareNative.ledger.push(uri); };',
});

const { videoDeps } = await import('../lib/challenge/share-native.ts');

test('공유하려고 받은 영상은 탈퇴 때 지울 파일 장부에 적고, 다음 공유 때 앞의 것을 지운다', async () => {
  state.files.add('file:///cache/acttub-share-1.mp4');
  state.files.add('file:///cache/other.mp4');
  const { uri } = await videoDeps.download('https://v/1.mp4');
  assert.deepEqual(state.ledger, [uri]);
  assert.deepEqual([...state.files], ['file:///cache/other.mp4', uri]);
});
