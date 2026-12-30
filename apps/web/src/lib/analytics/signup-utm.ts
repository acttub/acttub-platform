import { storeCampaignParams } from "@/lib/app-download/store-links";

/** 가입 요청(POST /v2/auth/signup)에 싣는 광고 표시 값. 서버가 새 계정의 최초 유입 출처로 남긴다. */
export type SignupUtm = Partial<Record<"source" | "medium" | "campaign" | "content" | "term", string>>;

const KEYS = ["source", "medium", "campaign", "content", "term"] as const;

function utmFromSearch(search: string): SignupUtm | null {
  const params = storeCampaignParams(search);
  // utm_source 가 없으면 유입으로 만들지 않는다. 표시 없는 방문을 직접 방문이라고 추정하지 않는다.
  if (!params.has("utm_source")) return null;
  const utm: SignupUtm = {};
  for (const key of KEYS) {
    const value = params.get(`utm_${key}`);
    if (value) utm[key] = value;
  }
  return utm;
}

// 이 문서가 처음 열린 주소의 값. 가입할 때까지 메모리에만 둔다. undefined 는 아직 읽지 않았다는 뜻이다.
let landed: SignupUtm | null | undefined;

/** 이 문서가 처음 열린 주소를 한 번만 읽는다. 사이트 안에서 옮겨 다닌 주소는 보지 않는다. */
export function captureSignupUtm(search: string): void {
  if (landed === undefined) landed = utmFromSearch(search);
}

export function signupUtm(): SignupUtm | null {
  return landed ?? null;
}

/** 네이버에 다녀오면 문서가 새로 열려 메모리가 빈다. 나가기 전에 이 탭에 두었던 값을 되돌린다. */
export function restoreSignupUtm(utm: SignupUtm | null | undefined): void {
  if (utm) landed = utm;
}
