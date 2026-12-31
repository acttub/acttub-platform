/** expo-image 에 넘길 서명 주소 사진. */
export type SignedImage = { uri: string; cacheKey: string };

/**
 * 서버는 볼 때마다 사진 주소를 새로 서명한다. 서명(쿼리)을 뗀 주소를 캐시 키로 써야 같은 사진을 다시 받지 않는다.
 * 올릴 때마다 저장 키를 새로 만들므로 같은 키에 다른 사진이 오지 않는다.
 */
export function signedImage(url: string): SignedImage;
export function signedImage(url: string | null | undefined): SignedImage | null;
export function signedImage(url: string | null | undefined): SignedImage | null {
  return url ? { uri: url, cacheKey: url.split('?')[0] } : null;
}
