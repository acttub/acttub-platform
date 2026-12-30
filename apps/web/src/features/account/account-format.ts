// 내 계정 화면의 표시 규칙(SOMA-834). 화면 없이 테스트한다.
import { koreanDate } from "@/features/billing/billing-flow";

export const PROVIDER_NAME: Record<string, string> = { google: "구글", naver: "네이버", kakao: "카카오", apple: "애플" };

/** 이메일 앞부분을 가린다: abcd@x.com -> a••••@x.com. */
export function maskEmail(email: string | null | undefined): string {
  if (!email) return "없어요";
  const at = email.indexOf("@");
  return at <= 0 ? email : `${email[0]}••••${email.slice(at)}`;
}

/** 서버의 문의 상태는 open·closed 둘이다(app.support-inquiry). 모르는 값은 「확인 중」으로 보인다. */
export function inquiryStatusLabel(status: string): string {
  return status === "closed" ? "종료" : "확인 중";
}

/** 10월 28일. 읽지 못하면 빈 문자열. */
export function shortDate(iso: string): string {
  return koreanDate(iso)?.replace(/^\d+년 /, "") ?? "";
}
