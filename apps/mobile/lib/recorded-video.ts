import { createHandoff } from './handoff.ts';

/**
 * 앱 내 촬영 결과 핸드오프 (SOMA-477).
 *
 * 촬영 화면이 찍은 영상을 업로드 화면으로 넘길 때 쓴다. prefill 과 같은 방식 —
 * 화면 사이를 라우터 파라미터로 큰 값(uri)을 나르면 지저분해서, 모듈 변수로
 * 한 번 얹고 업로드가 꺼내 간다. 꺼내면 비워져서 두 번 소비되지 않는다.
 */

export type RecordedVideo = {
  uri: string;
  /** 촬영이 잰 길이(ms). 못 쟀으면 null. */
  durationMs: number | null;
  name: string;
  /** 어디서 왔는지 — 앱에서 찍었으면 camera, 갤러리에서 골랐으면 gallery. 없으면 camera 로 본다. */
  source?: 'camera' | 'gallery';
};

// 촬영 뒤 챌린지에 올릴지 AI 분석할지 고르는 화면은 미리보기만 한다.
// 여기서 꺼내면 업로드·챌린지 올리기 화면이 촬영 결과를 못 받는다.
export const {
  set: setRecordedVideo,
  take: takeRecordedVideo,
  peek: peekRecordedVideo,
} = createHandoff<RecordedVideo>();
