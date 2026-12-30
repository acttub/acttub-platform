/** 브라우저 저장소가 하는 일 가운데 우리가 쓰는 셋. */
export type KeyStore = Pick<Storage, "getItem" | "setItem" | "removeItem">;

function memoryStore(): KeyStore {
  const values = new Map<string, string>();
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => void values.set(key, value),
    removeItem: (key) => void values.delete(key),
  };
}

const memory = { localStorage: memoryStore(), sessionStorage: memoryStore() };

/**
 * 브라우저 저장소. 쿠키와 저장소를 막은 브라우저는 읽기만 해도 던지므로, 그때는 이 문서가 열려 있는
 * 동안만 메모리에 둔다. 정적 프리렌더 중에도 같은 자리를 쓰지만 아무것도 담기지 않는다.
 */
export function browserStorage(kind: keyof typeof memory): KeyStore {
  if (typeof window === "undefined") return memory[kind];
  try {
    return window[kind] ?? memory[kind];
  } catch {
    return memory[kind];
  }
}

/** 저장해 둔 JSON. 없거나 깨졌으면 null. */
export function storedJson<T>(kind: keyof typeof memory, key: string): T | null {
  try {
    return JSON.parse(browserStorage(kind).getItem(key) ?? "null") as T | null;
  } catch {
    return null;
  }
}
