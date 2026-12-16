// DRIVE SCAFFOLD (drive-app): drive.sh mobile-up 이 apps/mobile/.drive-scaffold/ 에 복사하고 drive.sh down 이 지운다. 커밋하지 않는다.
// Expo 는 이 폴더에서 Metro 설정을 찾지 않는다. drive.sh 가 Metro 를 띄울 때 EXPO_OVERRIDE_METRO_CONFIG 로 이 경로를 줄 때만 읽힌다.
// 그래서 지우지 못하고 남아도 expo start·eas build·Release 빌드의 번들은 진짜 lib/provider-sdk 를 쓴다.
// 읽히면 앱이 lib/provider-sdk 를 부를 때 옆의 provider-sdk.ts 를 대신 준다(구글 버튼만 개발용 로그인).
const fs = require('fs');
const path = require('path');
const { getDefaultConfig } = require('expo/metro-config');

const root = path.resolve(__dirname, '..');
const own = path.join(root, 'metro.config.js');
const config = fs.existsSync(own) ? require(own) : getDefaultConfig(root);
const real = path.join(root, 'lib/provider-sdk.ts');
const stub = path.join(__dirname, 'provider-sdk.ts');
const upstream = config.resolver.resolveRequest;

config.resolver.resolveRequest = (context, moduleName, platform) => {
  const result = (upstream ?? context.resolveRequest)(context, moduleName, platform);
  if (result.type === 'sourceFile' && result.filePath === real && context.originModulePath !== stub) {
    return { type: 'sourceFile', filePath: stub };
  }
  return result;
};
// drive.sh mobile-up 은 Metro 로그에서 이 줄을 찾아 비계가 실제로 읽혔는지 확인한다.
console.log('DRIVE SCAFFOLD (drive-app): lib/provider-sdk 를 .drive-scaffold/provider-sdk.ts 로 바꿔 끼운다');

module.exports = config;
