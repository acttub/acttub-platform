import type { components } from './v2-schema';

/** 서버 계약(apps/api/spec/openapi.json)에서 만든 타입 하나. 요청·응답 타입은 손으로 쓰지 않고 여기서 가져온다. */
export type Schema<Name extends keyof components['schemas']> = components['schemas'][Name];

/** 스펙은 선택 칸으로 적었지만 서버가 늘 보내는 답(apps/api/CONTRACT.md §6-1). 칸이 모두 있는 것으로 본다. */
export type Filled<T> = T extends (infer Item)[] ? Filled<Item>[] : T extends object ? { [Key in keyof T]-?: Filled<T[Key]> } : T;
