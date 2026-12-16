// DRIVE SCAFFOLD (drive-app): drive.sh mobile-up 이 apps/mobile 에 복사하고 drive.sh down 이 지운다. 커밋하지 않는다.
// 앱이 lib/provider-sdk 를 부를 때 .drive-scaffold/provider-sdk.ts 를 대신 준다(구글 버튼만 개발용 로그인).
const path = require('path');
const { getDefaultConfig } = require('expo/metro-config');

const config = getDefaultConfig(__dirname);
const real = path.resolve(__dirname, 'lib/provider-sdk.ts');
const stub = path.resolve(__dirname, '.drive-scaffold/provider-sdk.ts');
const upstream = config.resolver.resolveRequest;

config.resolver.resolveRequest = (context, moduleName, platform) => {
  const result = (upstream ?? context.resolveRequest)(context, moduleName, platform);
  if (result.type === 'sourceFile' && result.filePath === real && context.originModulePath !== stub) {
    return { type: 'sourceFile', filePath: stub };
  }
  return result;
};

module.exports = config;
