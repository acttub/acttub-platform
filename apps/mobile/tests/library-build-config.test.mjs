import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';

const require = createRequire(import.meta.url);
const { addLibraryBuildConfig } = require('../plugins/with-library-build-config.js');

// Expo SDK 58 템플릿(expo-template-bare-minimum@58)의 루트 build.gradle 끝부분.
const SDK58 = `allprojects {
  repositories {
    google()
    mavenCentral()
  }
}

apply plugin: "expo-root-project"
apply plugin: "com.facebook.react.rootproject"
`;

test('AGP 9: 라이브러리 모듈의 BuildConfig 를 켜는 블록을 루트 프로젝트 플러그인보다 먼저 한 번 넣는다', () => {
  const out = addLibraryBuildConfig(SDK58);
  const block = out.indexOf("sub.plugins.withId('com.android.library')");
  assert.ok(block > 0);
  assert.match(out, /sub\.android\.buildFeatures\.buildConfig = true/);
  assert.ok(block < out.indexOf('apply plugin: "expo-root-project"'), '하위 모듈이 평가되기 전에 있어야 한다');
  assert.equal(addLibraryBuildConfig(out), out, '두 번 돌아도 그대로다');
});

test('AGP 9: 붙일 자리를 못 찾으면 조용히 넘어가지 않고 멈춘다', () => {
  assert.throws(() => addLibraryBuildConfig('allprojects {}\n'), /expo-root-project/);
});

test('AGP 9: 앱 설정에 플러그인이 등록돼 있다', () => {
  const app = JSON.parse(readFileSync(new URL('../app.json', import.meta.url), 'utf8'));
  assert.ok(app.expo.plugins.includes('./plugins/with-library-build-config.js'));
});
