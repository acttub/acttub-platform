import { apiFetch } from "@/lib/api/v2/client";
import { ApiError } from "@/lib/api/v2/errors";
import { postAuth } from "@/lib/auth/auth-request";
import { browserStorage } from "@/lib/browser-storage";
import { ACTTUB_CLIENT, API_BASE_URL } from "@/lib/config/env";
import {
  GUEST_BACKUP_KEY,
  getAccessToken,
  getRefreshToken,
  hasGuestSession,
  isMemberSession,
  sessionOwner,
  tokenOwner,
  type TokenPair,
} from "@/lib/auth/token-store";

// 로그인하면 이 브라우저의 게스트 연습을 회원 계정으로 옮긴다(account.guest 이관과 같은 길).
//
// 회원 토큰이 게스트 토큰 자리를 덮기 전에 게스트 토큰을 따로 둔다(GUEST_BACKUP_KEY). 옮기기에
// 실패하면 남겨 두어 같은 회원이 다시 로그인할 때 또 옮긴다. 옮겼거나, 로그아웃했거나, 다른 회원이 로그인하면 지운다.
type GuestBackup = TokenPair & { owner: string };

export type CarryOutcome = "none" | "moved" | "failed";

const store = () => browserStorage("localStorage");

function writeBackup({ access_token, refresh_token }: TokenPair, owner: string): void {
  store().setItem(GUEST_BACKUP_KEY, JSON.stringify({ access_token, refresh_token, owner }));
}

function readBackup(): GuestBackup | null {
  const raw = store().getItem(GUEST_BACKUP_KEY);
  if (!raw) return null;
  try {
    const pair = JSON.parse(raw) as GuestBackup;
    return pair.access_token && pair.refresh_token ? pair : null;
  } catch {
    return null;
  }
}

/** 회원 토큰을 넣기 직전에 부른다. 게스트가 있고 아직 회원이 아니면 게스트 토큰을 로그인하는 회원의 것으로 적어 따로 둔다. */
export function backupGuestBeforeLogin(member: TokenPair): void {
  if (!hasGuestSession() || isMemberSession()) return;
  const access = getAccessToken();
  const refresh = getRefreshToken();
  if (!access || !refresh) return;
  writeBackup({ access_token: access, refresh_token: refresh }, tokenOwner(member.refresh_token));
}

async function guestTransferCode(backup: GuestBackup): Promise<string | null> {
  const ask = (access: string) =>
    fetch(`${API_BASE_URL}/v2/guest/transfer-code`, {
      method: "POST",
      headers: { "X-Acttub-Client": ACTTUB_CLIENT, Authorization: `Bearer ${access}` },
    });
  let response = await ask(backup.access_token);
  if (response.status === 401) {
    const renewed = await postAuth("/v2/auth/refresh", "토큰 갱신", { refresh_token: backup.refresh_token });
    if (!renewed.response.ok) {
      // 게스트가 이미 끝났다(옮겨졌거나 닫혔다). 다시 닿을 수 없으니 보관본도 지운다.
      if (renewed.response.status === 401 || renewed.response.status === 422) store().removeItem(GUEST_BACKUP_KEY);
      return null;
    }
    const pair = renewed.payload as TokenPair;
    writeBackup(pair, backup.owner);
    response = await ask(pair.access_token);
  }
  if (response.status === 403) {
    // guest_transferred 등 — 이 게스트에서는 더 옮길 것이 없다.
    store().removeItem(GUEST_BACKUP_KEY);
    return null;
  }
  if (!response.ok) throw new ApiError(response.status, "transfer_code_failed", null);
  const payload = (await response.json()) as { code?: string };
  return payload.code ?? null;
}

/**
 * 회원 토큰을 넣은 뒤 부른다. 양쪽에 기억이 다 있으면(409 memory_choice_required) 회원 쪽 기억을
 * 남긴다 — 앱의 기본 선택과 같다. 실패하면(동의·프로필이 덜 찬 회원, 네트워크 등) 보관본을 남겨 두고
 * "failed" 를 돌려준다.
 */
export async function redeemGuestCarry(): Promise<CarryOutcome> {
  const backup = readBackup();
  if (!backup || !isMemberSession()) return "none";
  if (backup.owner !== sessionOwner()) {
    store().removeItem(GUEST_BACKUP_KEY);
    return "none";
  }
  let result: CarryOutcome;
  try {
    const code = await guestTransferCode(backup);
    if (!code) {
      result = readBackup() ? "failed" : "none";
    } else {
      const send = (body: { code: string; memory_choice?: "member" }) =>
        apiFetch<unknown>("/v2/guest-transfers", { method: "POST", body, consentPrompt: false });
      try {
        await send({ code });
      } catch (error) {
        if (!(error instanceof ApiError && error.code === "memory_choice_required")) throw error;
        await send({ code, memory_choice: "member" });
      }
      store().removeItem(GUEST_BACKUP_KEY);
      result = "moved";
    }
  } catch {
    result = "failed";
  }
  return result;
}
