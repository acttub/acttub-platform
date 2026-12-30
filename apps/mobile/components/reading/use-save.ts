import { useRef, useState } from 'react';

import type { LineDraft } from '@/lib/reading/line-edit';
import { getCurrent } from '@/lib/reading/store';
import { runTask } from '@/lib/run-task';

const rethrow = (error: unknown) => { throw error; };

// 화면을 다시 그리기도 전에 연달아 누를 수 있는 버튼은 요청을 시작하는 순간부터 막는다.
export function useLockedTask() {
  const lock = useRef(false);
  return (work: () => Promise<void>, fail: (e: unknown) => void = rethrow, done?: () => void) => {
    if (lock.current) return;
    lock.current = true;
    return runTask(work, fail, () => {
      lock.current = false;
      done?.();
    });
  };
}

/** 저장 중에는 다시 누르지 못하게 하고, 실패는 각 편집 칸이 보여 주는 값으로 바꾼다. */
export function useScriptSave<T extends string | boolean>(failure: (error: unknown) => T, { unmountOnSave = false } = {}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<T | null>(null);
  const save = (work: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    return runTask(
      work,
      (e) => {
        setError(failure(e));
        if (unmountOnSave) setBusy(false);
      },
      // 아래에 추가하는 칸은 성공하면 사라진다. 닫히기 전에는 다시 켜지 않는다.
      unmountOnSave ? undefined : () => setBusy(false),
    );
  };
  return { busy, error, setError, save };
}

/** 대본 전체와 배역별 대사 목록은 누른 줄로 편집기를 열고, 저장한 뒤에만 현재 대본을 다시 그린다. */
export function useLineEditor() {
  const [script, setScript] = useState(getCurrent);
  const [editing, setEditing] = useState<{ index: number; draft: LineDraft } | null>(null);
  if (!script) return null;

  const reload = () => setScript(getCurrent());
  const characterIdAt = (index: number) => {
    const line = script.lines[index];
    return line.type === 'dialogue' ? script.characters.find((c) => c.name === line.role)?.id ?? null : null;
  };
  const openEditor = (index: number, characterId = characterIdAt(index)) => {
    const line = script.lines[index];
    setEditing({ index, draft: { kind: line.type, characterId, text: line.text } });
  };
  const closeAfterSave = (close: () => void) => (saved: boolean) => {
    close();
    if (saved) reload();
  };
  const editor = {
    scriptId: script.id,
    lineId: editing ? script.lineIds[editing.index] ?? null : null,
    original: editing?.draft ?? null,
    characters: script.characters,
    onClose: closeAfterSave(() => setEditing(null)),
  };
  return { script, reload, characterIdAt, openEditor, closeAfterSave, editor };
}
