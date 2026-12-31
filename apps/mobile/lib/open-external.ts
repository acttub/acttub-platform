import { Linking } from 'react-native';

import { isHttpLink } from '@/lib/ads';

/**
 * 서버나 문서가 준 바깥 주소를 연다. http(s) 가 아니면 열지 않는다 — 전화 걸기나 다른 앱을 여는 주소가 섞여 와도 눌리지 않게 한다.
 * 열지 못해도 던지지 않는다. 우리가 코드에 적은 주소(스토어, 문의 채널)는 이 함수를 거치지 않는다.
 */
export async function openExternal(url: string | null | undefined): Promise<void> {
  if (!isHttpLink(url)) return;
  await Linking.openURL(url).catch(() => undefined);
}
