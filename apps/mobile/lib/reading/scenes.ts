import type { ScriptScene } from './types.ts';

export type SceneSpan = Pick<ScriptScene, 'no' | 'title' | 'start_line_id' | 'end_line_id'>;
export type Translate = (key: string, params?: Record<string, string | number>) => string;

/** 이 줄이 든 장면. 장면 밖이거나 장면의 줄이 대본에 없으면 undefined. */
export function sceneAt<T extends SceneSpan>(scenes: readonly T[], lineIds: readonly string[], index: number): T | undefined {
  return scenes.find((s) => {
    const from = lineIds.indexOf(s.start_line_id);
    const to = lineIds.indexOf(s.end_line_id);
    return from >= 0 && to >= from && index >= from && index <= to;
  });
}

/** 장면 이름. 제목이 없으면 「장면 N」. */
export function sceneName(scene: Pick<SceneSpan, 'no' | 'title'>, t: Translate): string {
  return scene.title ?? t('reading.rangeScene', { n: scene.no });
}

/** 지금 줄이 든 장면의 이름. 장면 제목이 없으면 「장면 N」, 장면 밖이면 대본 제목. */
export function sceneLabelAt(input: { title: string; scenes: readonly SceneSpan[]; lineIds: readonly string[]; index: number }, t: Translate): string {
  const scene = sceneAt(input.scenes, input.lineIds, input.index);
  return scene ? sceneName(scene, t) : input.title;
}
