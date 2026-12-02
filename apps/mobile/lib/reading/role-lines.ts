/**
 * 배역 수정 화면(SOMA-1203)이 보여 줄 한 배역의 대사 줄 — 순수 함수. 대사 줄은 배역 이름으로 배역을 가리키고 배역 이름은
 * 대본 안에서 유일하다(line-groups 와 같은 전제). 줄 인덱스를 돌려줘 부르는 쪽이 lineIds 와 짝을 맞춘다.
 */
import type { ScriptLine } from './types.ts';

/** 그 배역이 말하는 대사 줄의 인덱스, 대본 순서대로. */
export function roleLineIndexes(lines: ScriptLine[], name: string): number[] {
  const out: number[] = [];
  lines.forEach((line, i) => {
    if (line.type === 'dialogue' && line.role === name) out.push(i);
  });
  return out;
}
