import { useRouter } from 'expo-router';
import { useCallback, useState } from 'react';

import { logEvent } from '@/lib/analytics';
import { recordScriptFromDetail, setRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { getScriptDetail, rememberedMyRoles } from '@/lib/reading/store';
import type { ScriptCard } from '@/lib/reading/types';
import { runTask } from '@/lib/run-task';

/** 대본 없이 찍으면 용도 줄을 보이고, 이어하기로 잘못 열리지 않게 앞 대본과 장면을 비운다. */
export function recordWithoutScript(router: ReturnType<typeof useRouter>, from: 'list' | 'empty' | 'role') {
  setRecordScript(null);
  setContinueOrigin(null);
  const to = { pathname: '/record-video', params: { mode: 'ai', picker: '1' } } as const;
  if (from === 'role') return router.replace(to);
  logEvent('scene_start_no_script', { from });
  router.push(to);
}

export type SceneStartFrom = 'step' | 'card' | 'row';
/** opened: 카메라를 열었다 · roles: 배역을 몰라 배역 고르기 화면(app/scene-role)으로 보냈다 · failed: 대본을 못 받았다. */
export type SceneStartResult = 'opened' | 'roles' | 'failed';

/**
 * 연습 탭 「촬영하기」 — 대본 하나로 장면 촬영 카메라(app/record-video mode=scene)를 연다.
 * 내 배역은 그 대본의 마지막 회차 배역(서버 카드), 없으면 대본 만들기 때 기억한 배역이다. 그것도 없으면 리딩으로 보내지 않고
 * 배역 고르기 화면(app/scene-role)에서 고른 뒤 바로 찍는다(SOMA-1236). 대본 줄을 받아 촬영 화면 대본 보기(프롬프터)에 얹는다.
 */
export function useSceneStart() {
  const router = useRouter();
  const [opening, setOpening] = useState<string | null>(null);

  const start = useCallback(
    async (script: Pick<ScriptCard, 'id' | 'title' | 'my_character_names'>, from: SceneStartFrom): Promise<SceneStartResult> => {
      setOpening(script.id);
      let result: SceneStartResult = 'failed';
      await runTask(
        async () => {
          const roles = script.my_character_names.length ? script.my_character_names : await rememberedMyRoles(script.id);
          if (!roles.length) {
            router.push({ pathname: '/scene-role', params: { scriptId: script.id, from } });
            result = 'roles';
            return;
          }
          const detail = await getScriptDetail(script.id).catch(() => null);
          if (!detail) return;
          setRecordScript(recordScriptFromDetail(detail, roles, script.id));
          router.push({ pathname: '/record-video', params: { mode: 'scene', from } });
          result = 'opened';
        },
        (error) => { throw error; },
        () => setOpening(null),
      );
      return result;
    },
    [router],
  );

  return { start, opening };
}
