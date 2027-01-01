import { deviceStorage, type DeviceStorage } from './device-storage.ts';

export type SettingsStore = Pick<DeviceStorage, 'getItem' | 'setItem'>;

/** 기기에 남지 않아도 계속할 수 있는 설정에만 쓴다. 기기 모듈이 없는 환경에서는 읽을 값이 없다. */
export function settingsStore(): SettingsStore | null {
  try {
    return deviceStorage() ?? null;
  } catch {
    return null;
  }
}

/** 저장한 글이 JSON 객체인지까지만 본다. 안의 칸과 계정은 쓰는 곳에서 확인한다. */
export function parseStoredObject(raw: string | null): Record<string, unknown> | null {
  if (!raw) return null;
  try {
    const value: unknown = JSON.parse(raw);
    return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

export async function readSetting(key: string, store: SettingsStore | null = settingsStore()): Promise<string | null> {
  try {
    return (await store?.getItem(key)) ?? null;
  } catch {
    return null;
  }
}

export async function saveSetting(key: string, value: string, store: SettingsStore | null = settingsStore()): Promise<void> {
  try {
    await store?.setItem(key, value);
  } catch {
    // 저장에 실패해도 이번 실행에서 고른 값은 그대로 쓴다.
  }
}
