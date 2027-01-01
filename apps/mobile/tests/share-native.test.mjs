import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { beforeEach, test } from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

const state = {};
globalThis.__shareNative = state;

stubModules({
  '@/lib/api': 'export const api = {};',
  expo: 'export const requireOptionalNativeModule = () => null;',
  'expo-clipboard': 'export const setStringAsync = async () => undefined;',
  'expo-media-library/legacy': 'export {};',
  'react-native': 'export const Linking = {}; export const Platform = { OS: "ios" }; export const Share = {};',
  'react-native-share': `
    export default { shareSingle: async options => globalThis.__shareNative.story = options };
    export const Social = { InstagramStories: 'instagramstories' };
  `,
  'expo-file-system': `const s = globalThis.__shareNative;
    export class File {
      constructor(dir, name) { this.uri = name === undefined ? String(dir) : dir + '/' + name; }
      get name() { return this.uri.slice(this.uri.lastIndexOf('/') + 1); }
      delete() {
        s.calls.push(['delete', this.uri]);
        if (s.failDelete) throw Error('locked');
        s.files.delete(this.uri);
      }
      static async downloadFileAsync(url, target) {
        s.calls.push(['download', url, target.uri]);
        if (s.fail) throw new Error('net');
        s.files.add(target.uri);
        return { uri: target.uri, size: 10 };
      }
    }
    export class Directory { list() { return [...s.files].map(uri => new File(uri)); } }
    export const Paths = { cache: 'file:///cache' };`,
  '@/lib/account-files': 'export const trackTemporaryDeviceFile = async uri => { globalThis.__shareNative.calls.push(["track", uri]); };',
});

const { shareVideoToInstagramStory } = await import('../lib/challenge/share-native.ts');
const { downloadShareVideo, removeShareFile } = await import('../lib/challenge/share-files.ts');
const previous = 'file:///cache/acttub-share-1.mp4';
const other = 'file:///cache/other.mp4';
const uri = 'file:///cache/acttub-share-2030.mp4';
const url = 'https://v/1.mp4';

beforeEach((t) => {
  Object.assign(state, { files: new Set([previous, other]), calls: [], fail: false, failDelete: false });
  t.mock.method(Date, 'now', () => 2030);
});

test('설정: 스토리 App ID 는 fbsdk appID 와 같고 쿼리 스킴·사진첩 권한이 있다', async () => {
  const app = JSON.parse(readFileSync(new URL('../app.json', import.meta.url), 'utf8')).expo;
  const fb = app.plugins.find((p) => Array.isArray(p) && p[0] === 'react-native-fbsdk-next')[1];
  await shareVideoToInstagramStory('file:///cache/movie.mp4');
  assert.deepEqual(state.story, {
    appId: fb.appID, social: 'instagramstories', backgroundVideo: 'file:///cache/movie.mp4',
  });
  const share = app.plugins.find((p) => Array.isArray(p) && p[0] === 'react-native-share')[1];
  assert.ok(share.ios.includes('instagram-stories'));
  assert.deepEqual(share.android, ['com.instagram.android']);
  const media = app.plugins.find((p) => Array.isArray(p) && p[0] === 'expo-media-library')[1];
  assert.ok(media.savePhotosPermission && media.photosPermission);
  assert.ok(app.ios.infoPlist.NSPhotoLibraryAddUsageDescription);
});

test('지난 공유 영상만 지우고 캐시에 새 영상을 받은 뒤 파일 장부에 적는다', async () => {
  assert.deepEqual(await downloadShareVideo(url), { uri, size: 10 });
  assert.deepEqual(state.calls, [['delete', previous], ['download', url, uri], ['track', uri]]);
  assert.deepEqual([...state.files], [other, uri]);
  removeShareFile(uri);
  assert.deepEqual([...state.files], [other]);
});

test('새 영상 받기에 실패해도 지난 공유 영상은 먼저 지웠고, 장부에는 적지 않는다', async () => {
  state.fail = true;
  await assert.rejects(downloadShareVideo(url), /net/);
  assert.deepEqual(state.calls, [['delete', previous], ['download', url, uri]]);
  assert.deepEqual([...state.files], [other]);
});

test('임시 파일을 못 지워도 공유와 정리를 계속한다', async () => {
  state.failDelete = true;
  await downloadShareVideo(url);
  removeShareFile(uri);
  assert.deepEqual(state.calls, [['delete', previous], ['download', url, uri], ['track', uri], ['delete', uri]]);
});
