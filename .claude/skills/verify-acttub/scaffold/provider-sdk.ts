// VERIFY SCAFFOLD (verify-acttub): verify.sh mobile-up 이 apps/mobile/.verify-scaffold/ 에 복사하고 verify.sh down 이 지운다.
// 로그인 화면의 「Google로 계속하기」를 누르면 구글 SDK 대신 개발용 로그인(provider development) 자격을 돌려준다.
// 서버는 DEVELOPMENT_AUTH_PROVIDER=1 일 때만(로컬·dev) 이 자격을 받는다. 나머지 제공자와 함수는 진짜 모듈 그대로다.
import * as real from '../lib/provider-sdk';

export * from '../lib/provider-sdk';

const LOGIN_ID = '__VERIFY_LOGIN_ID__';

export function providerAdapter(provider: Parameters<typeof real.providerAdapter>[0]) {
  const adapter = real.providerAdapter(provider);
  if (provider !== 'google') return adapter;
  return {
    ...adapter,
    signIn: async () =>
      ({ provider: 'development', idToken: `${LOGIN_ID}:${LOGIN_ID}@example.com`, displayName: null }) as never,
    signOut: async () => {},
    disconnect: async () => {},
  };
}
