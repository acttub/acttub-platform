/**
 * 구간 고르기의 「인물」 탭(SOMA-1117) — 순수 함수. 화면을 모른다.
 *
 * 한 인물이 나오는 곳을 장면마다 하나씩 「그 장면에서 이 인물의 첫 대사 ~ 마지막 대사」로 묶는다. 장면 경계는 「장면」 탭과
 * 같은 것을 받는다. 그 인물의 줄은 그 이름의 대사와, 그 인물이 든 함께 말하는 줄(묶음 배역)이다(session-plan.turnRoles).
 * 고른 묶음을 「앞에서 N 대사 먼저」로 앞으로 늘릴 수 있다 — 대사만 세고 지문·장면은 세지 않으며 대본 처음을 넘지 않는다.
 * 서버는 그대로 시작·끝 한 구간을 받는다.
 */
import { turnRoles, type LineRange } from './session-plan.ts';
import type { ScriptCharacter, ScriptLine } from './types.ts';

export type AppearanceScene = LineRange & { no: number; title: string | null };
/** 앞에서 먼저 읽을 대사까지 넣은 구간 안의 그 인물 대사 수 — 시작을 앞 장면까지 당기면 거기 있는 대사도 센다. */
export function countRoleLines(
  lines: ScriptLine[],
  range: LineRange,
  characterId: string,
  characters: Pick<ScriptCharacter, 'id' | 'name' | 'member_ids'>[],
): number {
  const roles = new Set(turnRoles(characters, [characterId]));
  return lines.slice(Math.max(0, range.startIndex), range.endIndex + 1).filter((l) => l.type === 'dialogue' && roles.has(l.role)).length;
}

/** scene 이 null 이면 장면 나눔이 없는 대본의 전체 한 묶음이다. */
export type Appearance = LineRange & { scene: AppearanceScene | null };

/** 앞에서 먼저 읽을 대사 수의 범위. */
export const LEAD_MIN = 0;
export const LEAD_MAX = 10;

/**
 * 인물이 나오는 곳 — 장면 순서대로, 그 인물의 대사가 없는 장면은 뺀다. 장면이 없으면 대본 전체를 한 장면으로 본다.
 */
export function appearances(
  lines: ScriptLine[],
  scenes: AppearanceScene[],
  characterId: string,
  characters: Pick<ScriptCharacter, 'id' | 'name' | 'member_ids'>[],
): Appearance[] {
  const roles = new Set(turnRoles(characters, [characterId]));
  if (roles.size === 0) return [];
  const spans: { scene: AppearanceScene | null; startIndex: number; endIndex: number }[] =
    scenes.length > 0 ? scenes.map((scene) => ({ scene, startIndex: scene.startIndex, endIndex: scene.endIndex })) : [{ scene: null, startIndex: 0, endIndex: lines.length - 1 }];
  const out: Appearance[] = [];
  for (const span of spans) {
    let first = -1;
    let last = -1;
    for (let i = Math.max(0, span.startIndex); i <= span.endIndex && i < lines.length; i++) {
      const line = lines[i];
      if (line.type !== 'dialogue' || !roles.has(line.role)) continue;
      if (first < 0) first = i;
      last = i;
    }
    if (first >= 0) out.push({ scene: span.scene, startIndex: first, endIndex: last });
  }
  return out;
}

/** startIndex 를 앞 대사 n 줄만큼 당긴다. 앞 대사가 모자라면 대본의 첫 대사까지. n 이 0 이하면 그대로. */
export function extendStart(lines: ScriptLine[], startIndex: number, n: number): number {
  let index = startIndex;
  let left = Math.floor(n);
  for (let i = startIndex - 1; i >= 0 && left > 0; i--) {
    if (lines[i]?.type !== 'dialogue') continue;
    index = i;
    left -= 1;
  }
  return index;
}

/** 「앞에서 N 대사 먼저」 칸의 글 — 숫자면 0~10 안으로 당기고, 숫자가 아니면 null(칸을 떠날 때 마지막 바른 값으로 돌린다). */
export function clampLead(text: string): number | null {
  const raw = (text ?? '').trim();
  return /^\d+$/.test(raw) ? Math.min(LEAD_MAX, Math.max(LEAD_MIN, Number(raw))) : null;
}
