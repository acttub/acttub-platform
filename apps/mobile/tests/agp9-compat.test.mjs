import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';

const require = createRequire(import.meta.url);
const { addLibraryBuildConfig, setAgp8R8 } = require('../plugins/with-agp9-compat.js');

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

test('AGP 9: Release R8 을 AGP 8 처럼 돌리는 두 옵션을 gradle.properties 에 한 번씩만 적는다', () => {
  const r8 = (props) => Object.fromEntries(props.filter((p) => p.key?.startsWith('android.r8.')).map((p) => [p.key, p.value]));
  const template = [
    { type: 'comment', value: 'Enable R8 in release builds' },
    { type: 'property', key: 'android.enableMinifyInReleaseBuilds', value: 'true' },
    { type: 'property', key: 'android.r8.strictFullModeForKeepRules', value: 'true' },
  ];
  const out = setAgp8R8(template);
  // 멤버 없는 keep 규칙도 기본 생성자를 지킨다(WorkDatabase_Impl), 이름으로 찾는 자원을 남긴다(kakao_app_key).
  assert.deepEqual(r8(out), { 'android.r8.strictFullModeForKeepRules': 'false', 'android.r8.optimizedResourceShrinking': 'false' });
  assert.equal(out.filter((p) => p.key === 'android.r8.strictFullModeForKeepRules').length, 1, '있던 줄을 바꾸고 새로 쌓지 않는다');
  assert.deepEqual(out.slice(0, 2), template.slice(0, 2), '다른 줄은 그대로 둔다');
  assert.deepEqual(setAgp8R8(out), out, '두 번 돌아도 그대로다');
});

test('AGP 9: 앱 설정에 플러그인이 등록돼 있다', () => {
  const app = JSON.parse(readFileSync(new URL('../app.json', import.meta.url), 'utf8'));
  assert.ok(app.expo.plugins.includes('./plugins/with-agp9-compat.js'));
});
