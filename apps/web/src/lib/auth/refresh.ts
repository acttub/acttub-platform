import { responseError } from "../api/v2/errors";
import type { RefreshTokenResponse } from "../api/v2/types";
import { send } from "./auth-request";
import { markLoginExpired } from "./login-expired";
import { clearTokens, getAccessToken, getRefreshToken, isMemberSession, setTokens } from "./token-store";

async function refreshInsideLock(failedAccess?: string): Promise<string | null> {
  const currentAccess = getAccessToken();
  if (failedAccess !== undefined && currentAccess !== failedAccess) return currentAccess;

  // 회전 토큰은 락을 획득한 뒤 최대한 늦게 읽어야 다른 탭의 승자를 재사용할 수 있다.
  const sentRefresh = getRefreshToken();
  if (!sentRefresh) {
    clearTokens();
    return null;
  }

  const body = { refresh_token: sentRefresh };
  const { response, payload } = await send("/v2/auth/refresh", { method: "POST", body }, "토큰 갱신");
  const refused = response.status === 401 || response.status === 422;
  // 그 사이 다른 탭이 먼저 회전했거나 게스트가 끝났다. 저장된 것을 채택하고, 늦은 답으로 덮거나 끝내지 않는다.
  const superseded = getRefreshToken() !== sentRefresh;
  if (superseded && (response.ok || refused)) return getAccessToken();
  if (response.ok) {
    const tokens = payload as RefreshTokenResponse;
    setTokens(tokens);
    return tokens.access_token;
  }

  const rejection = responseError(response, payload);
  if (!refused) {
    // 다른 기기에서 탈퇴한 계정이다. 저장한 이름과 이메일까지 지운다(client.ts 의 403 과 같다).
    if (rejection.code === "account_deactivated" && !superseded) clearTokens();
    throw rejection;
  }
  const member = isMemberSession();
  clearTokens();
  // 이 게스트에는 다시 닿을 수 없다. 웹은 새 게스트를 만들지 않는다(account.guest).
  if (!member) return null;
  // 웹 회원의 로그인이 풀렸다. 다시 로그인하라고 알린다.
  markLoginExpired();
  throw rejection;
}

// 조회 도중 실패해도 한 번 쓴 회전 토큰으로 POST를 다시 보내지 않는다. 기존 오류와 안내 문구는 보존한다.
const failedRefresh = new WeakSet<Error>();
export const isRefreshFailure = (error: Error) => failedRefresh.has(error);

let inFlight: Promise<string | null> | null = null;

async function refreshOnce(failedAccess?: string): Promise<string | null> {
  const refresh = () => refreshInsideLock(failedAccess);
  const locks = typeof navigator === "undefined" ? undefined : navigator.locks;
  try {
    return await (locks ? locks.request("acttub.refresh", refresh) : refresh());
  } catch (error) {
    if (error instanceof Error) failedRefresh.add(error);
    throw error;
  } finally {
    inFlight = null;
  }
}

/** 같은 탭의 요청들은 갱신 하나를 함께 기다리고, 탭 사이에서는 Web Locks 로 한 번에 하나만 돈다. */
export function refreshAccessToken(failedAccess?: string): Promise<string | null> {
  return (inFlight ??= refreshOnce(failedAccess));
}
