// 웹과 함께 쓰는 규칙(packages/shared)이 앱 폴더 밖에 있어 Metro 가 그 폴더도 읽게 한다. 앱은 pnpm 워크스페이스에 넣지
// 않고 lib/ 의 kst·markdown·auditions·admissions 가 상대 경로로 가져온다.
const path = require('path');
const { getDefaultConfig } = require('expo/metro-config');

const config = getDefaultConfig(__dirname);
config.watchFolders.push(path.resolve(__dirname, '../../packages/shared'));

// 앱 결제 라이브러리(react-native-purchases)가 웹 결제 코드를 늘 함께 불러온다. 쓰는 곳은 Expo Go 와 웹뿐이라 배포용
// iOS·안드로이드 묶음에서는 빈 모듈로 바꾼다.
const WEB_BILLING = '@revenuecat/purchases-js-hybrid-mappings';
config.resolver.resolveRequest = (context, moduleName, platform) =>
  moduleName === WEB_BILLING && !context.dev && platform !== 'web'
    ? { type: 'empty' }
    : context.resolveRequest(context, moduleName, platform);

module.exports = config;
