import type { MemoryField } from '../api';

/**
 * 배우 기억(practice.memory)의 화면 규칙. 성별·나이는 프로필로 옮겼다 — 코치는 영상이나 말투에서 그것을
 * 추론하지 않는다. 배우가 직접 적거나 고친 값은 코치가 덮지 않으므로 "내가 적은 값"을 표시한다. 값은 1,000자까지다.
 */
const FIELDS: MemoryField[] = ['goal', 'blockage', 'wants', 'habits', 'avoid'];
/** 코치가 더 채우지 않는 옛 칸. 예전에 적힌 값이 남아 있을 때만 보여 고치거나 지우게 한다. */
const OLD_FIELDS: MemoryField[] = ['speech_self', 'speech_actual'];

/** 화면에 둘 칸들. `filled` 는 값이 있는 칸이다. */
export function memoryFields(filled: readonly string[]): MemoryField[] {
  return [...FIELDS, ...OLD_FIELDS.filter((field) => filled.includes(field))];
}

export const MEMORY_VALUE_MAX = 1_000;

export function memoryValueTooLong(value: string): boolean {
  return value.trim().length > MEMORY_VALUE_MAX;
}
