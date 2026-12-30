import { requireOptionalNativeModule, type NativeModule } from 'expo';

/**
 * iOS 에서 전화 등으로 소리가 끊긴 것을 알린다. 재생기와 인식기는 저마다 자기가 멈춘 것만 알리고 기기 기본 목소리(expo-speech)는
 * 아무것도 알리지 않아서, 어느 차례에 끊겨도 받을 수 있게 오디오 세션을 직접 듣는다. 모듈이 없는 실행(안드로이드·Expo Go·테스트)에서는
 * 아무것도 하지 않는다.
 */
declare class AudioInterruptionNative extends NativeModule<{ onInterrupt: () => void }> {}

const native = requireOptionalNativeModule<AudioInterruptionNative>('AudioInterruption');

export function onAudioInterrupted(listener: () => void): () => void {
  const sub = native?.addListener('onInterrupt', listener);
  return () => sub?.remove();
}
