/** 촬영을 마친 뒤 할 일. `to`가 null 이면 앞 화면으로 돌아간다. */
export type AfterRecording =
  /** 영상은 이미 넘겼다 — 보관하지 않고 바로 떠난다. */
  | { kind: 'leave'; to: '/line-pick' | { pathname: '/challenge-upload'; params: { challengeId: string; line: string; work: string } } | null }
  /** 보관하고 그 영상을 새 연습 화면에 넘긴다. */
  | { kind: 'coach'; to: '/upload' | null }
  /** 보관하고 그 대본에 「찍었어요」를 남긴 뒤 결과 화면으로 간다. */
  | { kind: 'scene'; scriptId: string }
  /** 보관만 한다. */
  | { kind: 'plain' };

export function afterRecording(
  mode: string | undefined,
  from: {
    challengeId?: string;
    line?: string;
    work?: string;
    /** 뒤에 새 연습 화면이 없다. 있는데 또 열면 다음 테이크(이어하기)가 새 연습으로 바뀐다(SOMA-672). */
    opensUpload?: boolean;
    scriptId?: string | null;
  },
): AfterRecording {
  if (mode === 'challenge') {
    // 대사가 정해지지 않았으면 올릴 대사를 먼저 고른다(C9.16).
    if (!from.challengeId) return { kind: 'leave', to: '/line-pick' };
    const { challengeId, line = '', work = '' } = from;
    return { kind: 'leave', to: { pathname: '/challenge-upload', params: { challengeId, line, work } } };
  }
  if (mode === 'ai') return { kind: 'coach', to: from.opensUpload ? '/upload' : null };
  if (mode === 'scene' && from.scriptId) return { kind: 'scene', scriptId: from.scriptId };
  if (mode === 'plain') return { kind: 'plain' };
  return { kind: 'leave', to: null };
}
