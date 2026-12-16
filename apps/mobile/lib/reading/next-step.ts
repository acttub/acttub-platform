/**
 * 리딩을 센 회차로 마친 화면의 「내일 할 것」 한 줄과 알림 행(SOMA-1234). 순수 함수.
 *
 * 다른 날 다시 오는 사람이 적고, 알림 권한이 없어 저녁 리마인드를 못 받는 사람이 많다. 끝 화면에서 다음 날 할 일을
 * 하나 정해 주고 그 자리에서 알림을 켜게 한다. 서버를 부르지 않고 이번 회차의 구간과 가리기만으로 고른다.
 */
import type { MaskMode } from './store.ts';
import type { ScriptLine, ScriptScene } from './types.ts';

// 알림 행 문구에는 시각을 넣지 않는다. 서버 연습 알림은 고정 시각이 아니고(그날 첫 연습 + 23.5시간, SOMA-1126 이후)
// 회원 10%는 비교군이라 받지 않는다(docs/specs/account/notification.md 「개인화 연습 알림」). 그래서 약속이 아니라 켜짐 여부만 말한다.

export type NextStepKind = 'next_scene' | 'mask' | 'solo';

export type NextStep = {
  kind: NextStepKind;
  titleKey: string;
  bodyKey: string;
  /** bodyKey 의 {{scene}}. 이어 읽을 장면 이름을 모르면 null. */
  scene: string | null;
};

/** 이번 구간이 대본의 첫 대사부터 끝까지인가. */
export function coversWholeScript(lines: readonly ScriptLine[], startIndex: number, endIndex: number): boolean {
  return startIndex <= lines.findIndex((l) => l.type === 'dialogue') && endIndex >= lines.length - 1;
}

function sceneAt(
  scenes: readonly Pick<ScriptScene, 'no' | 'title' | 'start_line_id' | 'end_line_id'>[],
  lineIds: readonly string[],
  index: number,
) {
  return scenes.find((s) => {
    const from = lineIds.indexOf(s.start_line_id);
    const to = lineIds.indexOf(s.end_line_id);
    return from >= 0 && to >= from && index >= from && index <= to;
  });
}

/**
 * 내일 할 것을 고른다.
 * 1. 일부 구간만 읽었고 뒤에 대사가 더 있으면 → 이어 읽기. 뒤 대사가 다른 장면이면 그 장면 이름, 같은 장면이거나 장면을 모르면 「읽던 곳 다음부터」.
 * 2. 가리지 않고 읽었으면 → 내 대사 가리고 읽기.
 * 3. 이미 가리고 읽었으면 → 상대 대사 없이 혼자 처음부터.
 * 가리기는 회차를 마친 시점의 값이다(읽는 중에 바꿨으면 마지막 값).
 */
export function pickNextStep(input: {
  lines: readonly ScriptLine[];
  lineIds: readonly string[];
  scenes: readonly Pick<ScriptScene, 'no' | 'title' | 'start_line_id' | 'end_line_id'>[];
  startIndex: number;
  endIndex: number;
  maskMode: MaskMode;
  t: (key: string, params?: Record<string, string | number>) => string;
}): NextStep {
  if (!coversWholeScript(input.lines, input.startIndex, input.endIndex)) {
    const next = input.lines.findIndex((l, i) => i > input.endIndex && l.type === 'dialogue');
    if (next >= 0) {
      const nextScene = sceneAt(input.scenes, input.lineIds, next);
      const lastScene = sceneAt(input.scenes, input.lineIds, input.endIndex);
      const named = nextScene && nextScene !== lastScene ? nextScene : null;
      return {
        kind: 'next_scene',
        titleKey: 'reading.nextStepSceneTitle',
        bodyKey: named ? 'reading.nextStepSceneBody' : 'reading.nextStepContinueBody',
        scene: named ? (named.title ?? input.t('reading.rangeScene', { n: named.no })) : null,
      };
    }
  }
  if (input.maskMode === 'none') {
    return { kind: 'mask', titleKey: 'reading.nextStepMaskTitle', bodyKey: 'reading.nextStepMaskBody', scene: null };
  }
  return { kind: 'solo', titleKey: 'reading.nextStepSoloTitle', bodyKey: 'reading.nextStepSoloBody', scene: null };
}

/** 알림 행의 모양. hidden 은 행을 그리지 않는다. */
export type NotifyState = 'ask' | 'on' | 'off_setting' | 'denied' | 'hidden';

/**
 * 알림 행을 고른다. 회원이 아니거나 이 기기가 토큰을 올릴 수 없으면(status 가 null) 숨긴다.
 * 권한이 없으면 다시 물을 수 있을 때 체크 상자, 없으면 설정 안내. 권한이 있으면 저녁 리마인드 토글을 본다.
 */
export function notifyStateOf(input: {
  member: boolean;
  status: { granted: boolean; canAskAgain: boolean; eveningReminder: boolean } | null;
}): NotifyState {
  if (!input.member || !input.status) return 'hidden';
  const { granted, canAskAgain, eveningReminder } = input.status;
  if (!granted) return canAskAgain ? 'ask' : 'denied';
  return eveningReminder ? 'on' : 'off_setting';
}
