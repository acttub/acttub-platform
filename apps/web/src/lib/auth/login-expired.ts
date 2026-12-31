import { browserStorage } from "../browser-storage";
import { announceAuthChange } from "./token-store";

// 회원 로그인이 풀린 것을 이 탭에 남긴다(SOMA-834). 회원의 갱신이 거절되면
// 이 표시를 세운다 — 화면은 "로그인이 풀렸어요" 안내를 띄운다. 다시 로그인하거나 닫으면 지운다.
const KEY = "acttub.web.login_expired";
const store = () => browserStorage("sessionStorage");

export function markLoginExpired(): void {
  store().setItem(KEY, "1");
  announceAuthChange();
}

export function clearLoginExpired(): void {
  store().removeItem(KEY);
  announceAuthChange();
}

export function isLoginExpired(): boolean {
  return store().getItem(KEY) === "1";
}
