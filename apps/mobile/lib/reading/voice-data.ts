/** 목소리 목록과 예시 음성은 배열을 객체로 받지 않고, 공백뿐인 글도 버린다. */
export const isRecord = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
export const nonEmpty = (v: unknown): v is string => typeof v === 'string' && v.trim().length > 0;
