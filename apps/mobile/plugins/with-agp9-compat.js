// Expo SDK 58(RN 0.88)이 쓰는 AGP 9 에서 안드로이드 빌드·Release 실행이 AGP 8 때처럼 되게 맞춘다.
//
// 1. 라이브러리 모듈의 BuildConfig 생성을 켠다. AGP 9 는 라이브러리의 buildFeatures.buildConfig 를 기본으로 끈다.
//    airbridge-expo-sdk·react-native-google-mobile-ads·@react-native-google-signin/google-signin 은 buildConfigField 를 쓰면서
//    이 기능을 켜지 않아 「defaultConfig contains custom BuildConfig fields, but the feature is disabled」로 빌드가 멈춘다.
//    루트 build.gradle 에서 라이브러리 플러그인이 붙는 순간 켠다. expo-root-project·com.facebook.react.rootproject 가
//    하위 모듈을 먼저 평가하므로 그 둘을 붙이기 전에 둔다.
// 2. Release 의 R8 을 AGP 8 처럼 돌린다. 둘 다 안 하면 Release 앱이 켜지자마자 꺼졌다(디버그 빌드는 R8 을 안 써 멀쩡하다).
//    - android.r8.strictFullModeForKeepRules=false: AGP 9 는 멤버를 적지 않은 `-keep class X` 가 기본 생성자를 지키지 않는다.
//      라이브러리가 들고 오는 옛 규칙이 이 뜻에 기댄다(room-runtime 2.2.5 의 `-keep class * extends androidx.room.RoomDatabase` 등).
//      켜 두면 WorkDatabase_Impl 의 생성자가 지워져 「Failed to create an instance of androidx.work.impl.WorkDatabase」.
//    - android.r8.optimizedResourceShrinking=false: AGP 9 의 R8 자원 줄이기는 `getIdentifier("kakao_app_key", "string", …)` 처럼
//      이름으로 찾는 자원을 못 보고 지운다. 켜 두면 카카오 로그인 모듈이 「string resource `kakao_app_key` not found」.
//    AGP 11 에서 이 옵션들이 없어지므로 그 전에 라이브러리 규칙과 자원 남기기(res/raw/keep.xml)를 다시 본다.
const { withGradleProperties, withProjectBuildGradle } = require('@expo/config-plugins');

const MARKER = '// with-agp9-compat';
const BLOCK = `${MARKER}: AGP 9 에서 buildConfigField 를 쓰는 라이브러리가 빌드되게 한다.
subprojects { sub ->
  sub.plugins.withId('com.android.library') {
    sub.android.buildFeatures.buildConfig = true
  }
}

`;
const ANCHOR = /^apply plugin: "expo-root-project"$/m;
const AGP8_R8 = { 'android.r8.strictFullModeForKeepRules': 'false', 'android.r8.optimizedResourceShrinking': 'false' };

function addLibraryBuildConfig(contents) {
  if (contents.includes(MARKER)) return contents;
  if (!ANCHOR.test(contents)) {
    throw new Error('with-agp9-compat: 루트 build.gradle 에서 apply plugin: "expo-root-project" 줄을 찾지 못했다');
  }
  return contents.replace(ANCHOR, (line) => `${BLOCK}${line}`);
}

function setAgp8R8(properties) {
  const rest = properties.filter((item) => !(item.type === 'property' && item.key in AGP8_R8));
  return [...rest, ...Object.entries(AGP8_R8).map(([key, value]) => ({ type: 'property', key, value }))];
}

module.exports = function withAgp9Compat(config) {
  config = withProjectBuildGradle(config, (cfg) => {
    if (cfg.modResults.language === 'groovy') cfg.modResults.contents = addLibraryBuildConfig(cfg.modResults.contents);
    return cfg;
  });
  return withGradleProperties(config, (cfg) => {
    cfg.modResults = setAgp8R8(cfg.modResults);
    return cfg;
  });
};
module.exports.addLibraryBuildConfig = addLibraryBuildConfig;
module.exports.setAgp8R8 = setAgp8R8;
