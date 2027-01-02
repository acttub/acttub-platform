/** 앱 광고, 공지, 블로그가 받는 그림의 형식과 크기. 화면이 보내기 전에 보고, 서버가 받을 때 다시 본다. */
export const IMAGE_TYPES = ['image/png', 'image/jpeg', 'image/webp']
export const MAX_IMAGE_BYTES = 2 * 1024 * 1024
export const IMAGE_ERRORS = { 413: '그림은 2MB까지 올릴 수 있어요.', 415: '그림은 PNG, JPEG, WebP만 올릴 수 있어요.' }
