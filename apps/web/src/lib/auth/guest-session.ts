import { emitGuestEnded } from "./session-events";
import { clearTokens } from "./token-store";

/**
 * 이 게스트에는 다시 닿을 수 없다 — 서버가 갱신을 거절했거나, 계정이 닫혔거나, 앱으로 옮겨졌다. 토큰을
 * 지우고 알리기만 한다. 웹은 새 게스트를 만들지 않는다(account.guest).
 */
export function endGuestSession(): null {
  clearTokens();
  emitGuestEnded();
  return null;
}
