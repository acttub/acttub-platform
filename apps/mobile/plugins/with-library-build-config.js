// 안드로이드 라이브러리 모듈의 BuildConfig 생성을 켠다.
// Expo SDK 58(RN 0.88)은 AGP 9 를 쓰고, AGP 9 는 라이브러리의 buildFeatures.buildConfig 를 기본으로 끈다.
// airbridge-expo-sdk·react-native-google-mobile-ads·@react-native-google-signin/google-signin 은 buildConfigField 를 쓰면서
// 이 기능을 켜지 않아 「defaultConfig contains custom BuildConfig fields, but the feature is disabled」로 빌드가 멈춘다.
// 루트 build.gradle 에서 라이브러리 플러그인이 붙는 순간 켠다. expo-root-project·com.facebook.react.rootproject 가
// 하위 모듈을 먼저 평가하므로 그 둘을 붙이기 전에 둔다.
const { withProjectBuildGradle } = require('@expo/config-plugins');

const MARKER = '// with-library-build-config';
const BLOCK = `${MARKER}: AGP 9 에서 buildConfigField 를 쓰는 라이브러리가 빌드되게 한다.
subprojects { sub ->
  sub.plugins.withId('com.android.library') {
    sub.android.buildFeatures.buildConfig = true
  }
}

`;
const ANCHOR = /^apply plugin: "expo-root-project"$/m;

function addLibraryBuildConfig(contents) {
  if (contents.includes(MARKER)) return contents;
  if (!ANCHOR.test(contents)) {
    throw new Error('with-library-build-config: 루트 build.gradle 에서 apply plugin: "expo-root-project" 줄을 찾지 못했다');
  }
  return contents.replace(ANCHOR, (line) => `${BLOCK}${line}`);
}

module.exports = function withLibraryBuildConfig(config) {
  return withProjectBuildGradle(config, (cfg) => {
    if (cfg.modResults.language === 'groovy') cfg.modResults.contents = addLibraryBuildConfig(cfg.modResults.contents);
    return cfg;
  });
};
module.exports.addLibraryBuildConfig = addLibraryBuildConfig;
