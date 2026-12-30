import type { AuthUser } from './api.ts';
import { parseStoredObject } from './device-settings.ts';

export const AUTH_CREDENTIAL_SCHEMA_VERSION = 1;
export const AUTH_CREDENTIAL_KEY = 'acttub.authCredentials';
export const LEGACY_ACCESS_KEY = 'acttub.accessToken';
export const LEGACY_REFRESH_KEY = 'acttub.refreshToken';
export const LEGACY_USER_KEY = 'acttub.authUser';

export type AuthCredentialRecord = {
  schemaVersion: number;
  accessToken: string;
  refreshToken: string;
  user: AuthUser;
};

export type AuthCredentialStorage = {
  getItem: (key: string) => Promise<string | null>;
  setItem: (key: string, value: string) => Promise<void>;
  deleteItem: (key: string) => Promise<void>;
};

/**
 * 「지우는 중」 표시. 토큰과 다른 저장소에 둔다 — 토큰 저장소가 지우기를 거절해도 다음에 켤 때 지울 것이 있음을 안다.
 */
export type PendingClearMark = {
  isSet: () => Promise<boolean>;
  set: () => Promise<void>;
  remove: () => Promise<void>;
};

const NO_MARK: PendingClearMark = { isSet: async () => false, set: async () => undefined, remove: async () => undefined };

const LEGACY_KEYS = [LEGACY_ACCESS_KEY, LEGACY_REFRESH_KEY, LEGACY_USER_KEY] as const;
const ALL_KEYS = [AUTH_CREDENTIAL_KEY, ...LEGACY_KEYS];

function isUser(value: unknown): value is AuthUser {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return false;
  const candidate = value as Partial<AuthUser>;
  return (
    typeof candidate.id === 'string' &&
    candidate.id.length > 0 &&
    (candidate.email === null || typeof candidate.email === 'string') &&
    (candidate.status === 'active' || candidate.status === 'deactivated')
  );
}

function decodeBase64Url(value: string): string | null {
  if (!value || value.length % 4 === 1) return null;
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
  let accumulator = 0;
  let bitCount = 0;
  let decoded = '';

  for (const character of value) {
    const digit = alphabet.indexOf(character);
    if (digit < 0) return null;
    accumulator = (accumulator << 6) | digit;
    bitCount += 6;
    if (bitCount >= 8) {
      bitCount -= 8;
      decoded += String.fromCharCode((accumulator >> bitCount) & 0xff);
      accumulator &= bitCount === 0 ? 0 : (1 << bitCount) - 1;
    }
  }
  return bitCount === 0 || accumulator === 0 ? decoded : null;
}

export function readJwtSubject(token: string): string | null {
  const parts = token.split('.');
  if (parts.length !== 3 || !parts[1]) return null;
  try {
    const subject = parseStoredObject(decodeBase64Url(parts[1]))?.sub;
    return typeof subject === 'string' && subject.length > 0 ? subject : null;
  } catch {
    return null;
  }
}

function parseRecord(raw: string): AuthCredentialRecord | null {
  const value = parseStoredObject(raw);
  if (
    value?.schemaVersion !== AUTH_CREDENTIAL_SCHEMA_VERSION ||
    typeof value.accessToken !== 'string' ||
    value.accessToken.length === 0 ||
    typeof value.refreshToken !== 'string' ||
    value.refreshToken.length === 0 ||
    !isUser(value.user) ||
    readJwtSubject(value.accessToken) !== value.user.id
  ) return null;
  return value as AuthCredentialRecord;
}

/** 사용자를 새로 확인한 경우 이전 계정의 이메일과 상태는 넘기지 않는다. */
function userFromSubject(id: string): AuthUser {
  return { id, email: null, status: 'active' };
}

export function createAuthCredentialStore(storage: AuthCredentialStorage, pendingClear: PendingClearMark = NO_MARK) {
  /** 지우고, 지우지 못한 것만 돌려준다. */
  async function removeKeys(keys: readonly string[]): Promise<string[]> {
    const results = await Promise.allSettled(keys.map((key) => storage.deleteItem(key)));
    return keys.filter((_, i) => results[i].status === 'rejected');
  }

  /**
   * 기기의 토큰을 지운다. 실패하면 한 번 더 지우고, 그래도 남으면 표시를 둔 채 끝내 다음에 켤 때(load) 다시 지운다.
   * 표시를 먼저 적어 지우는 도중에 앱이 꺼져도 로그인이 되살아나지 않는다. 던지지 않는다.
   */
  async function clear(): Promise<void> {
    await pendingClear.set().catch(() => undefined);
    const left = await removeKeys(ALL_KEYS);
    if (left.length > 0 && (await removeKeys(left)).length > 0) return;
    await pendingClear.remove().catch(() => undefined);
  }

  async function save(
    accessToken: string,
    refreshToken: string,
    user: AuthUser,
  ): Promise<AuthCredentialRecord> {
    const record: AuthCredentialRecord = {
      schemaVersion: AUTH_CREDENTIAL_SCHEMA_VERSION,
      accessToken,
      refreshToken,
      user,
    };
    const raw = JSON.stringify(record);
    if (parseRecord(raw) === null) {
      throw new Error('유효한 인증 credential을 저장할 수 없습니다.');
    }
    await storage.setItem(AUTH_CREDENTIAL_KEY, raw);
    // 새 로그인이 옛 토큰을 덮었다. 표시가 남으면 다음에 켤 때 이 로그인을 지운다.
    await pendingClear.remove().catch(() => undefined);
    await removeKeys(LEGACY_KEYS);
    return record;
  }

  async function saveRefreshed(
    accessToken: string,
    refreshToken: string,
    currentUser: AuthUser,
  ): Promise<AuthCredentialRecord> {
    const subject = readJwtSubject(accessToken);
    if (!subject) {
      throw new Error('refresh credential의 사용자 정보를 확인할 수 없습니다.');
    }
    const refreshedUser = subject === currentUser.id ? currentUser : userFromSubject(subject);
    return save(accessToken, refreshToken, refreshedUser);
  }

  async function load(): Promise<AuthCredentialRecord | null> {
    if (await pendingClear.isSet().catch(() => false)) {
      await clear();
      return null;
    }
    const stored = await storage.getItem(AUTH_CREDENTIAL_KEY);
    if (stored !== null) {
      const record = parseRecord(stored);
      if (record) return record;
      await clear();
      return null;
    }

    const [accessToken, refreshToken, storedUser] = await Promise.all(LEGACY_KEYS.map((key) => storage.getItem(key)));
    if (accessToken === null && refreshToken === null && storedUser === null) return null;
    if (!accessToken || !refreshToken) {
      await clear();
      return null;
    }

    const subject = readJwtSubject(accessToken);
    const legacyUser = parseStoredObject(storedUser);
    const user = isUser(legacyUser) ? legacyUser : subject ? userFromSubject(subject) : null;
    if (!user || subject !== user.id) {
      await clear();
      return null;
    }
    return save(accessToken, refreshToken, user);
  }

  return {
    clear,
    load,
    save,
    saveRefreshed,
  };
}
