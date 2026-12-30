import { createHandoff } from '../handoff.ts';
import type { LineKind } from '../reading/types.ts';

/**
 * 코칭 촬영 화면에 띄울 대본. 「내 대본으로 찍기」·대본 만들기 「지금 찍을래요」가 카메라를 열기 직전에 넣고,
 * 촬영 화면이 처음 그릴 때 꺼내며 비운다 — 다른 길로 연 카메라에 지난 대본이 남지 않는다.
 */
/** lang 은 대사의 말(서버가 단 ISO 639-1, SOMA-751) — 촬영 프롬프터 「말하면 넘기기」가 그 말로 알아듣는다. */
export type RecordScriptLine = { kind: LineKind; speaker: string | null; text: string; mine: boolean; lang?: string | null };
/** scriptId·role 은 연습 탭 「촬영하기」(장면 촬영)만 싣는다 — 찍은 장면을 그 대본의 단계(lib/practice/scene-takes)에 남긴다. */
export type RecordScript = { title: string; lines: RecordScriptLine[]; scriptId?: string; role?: string | null };

const pending = createHandoff<RecordScript | null>();

export function setRecordScript(script: RecordScript | null): void {
  pending.set(script && script.lines.length > 0 ? script : null);
}

export const takeRecordScript = pending.take;

/** 리딩 대본(서버 상세)을 촬영 카드 모양으로 바꾼다. 내 배역 이름의 대사는 mine 이다. */
export function recordScriptFromDetail(
  detail: {
    title: string;
    characters: readonly { id: string; name: string }[];
    lines: readonly { kind: LineKind; character_id: string | null; text: string; lang?: string | null }[];
  },
  myNames: readonly string[],
  scriptId?: string,
): RecordScript {
  const names = new Map(detail.characters.map((c) => [c.id, c.name]));
  return {
    title: detail.title,
    ...(scriptId !== undefined && { scriptId, role: myNames.join(', ') }),
    lines: detail.lines.map((line) => {
      const speaker = line.character_id ? (names.get(line.character_id) ?? null) : null;
      const base = { kind: line.kind, speaker, text: line.text, mine: speaker !== null && myNames.includes(speaker) };
      return line.lang ? { ...base, lang: line.lang } : base;
    }),
  };
}

/** 대본 만들기 결과(줄마다 인물 이름)를 촬영 카드 모양으로 바꾼다. */
export function recordScriptFromCocreated(
  script: { title: string; lines: readonly { kind: LineKind; character?: string | null; text: string }[] },
  myName: string,
): RecordScript {
  return {
    title: script.title,
    lines: script.lines.map((line) => {
      const speaker = line.kind === 'dialogue' ? (line.character ?? null) : null;
      return { kind: line.kind, speaker, text: line.text, mine: speaker !== null && speaker === myName };
    }),
  };
}
