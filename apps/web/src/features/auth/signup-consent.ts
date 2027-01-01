// 웹 가입 동의 줄 구성(SOMA-834). 앱 가입 화면(apps/mobile/app/consent.tsx, lib/consent-entry-submission.ts)과 같은 묶음 규칙을 따른다.
// 줄은 넷이다: [필수] 만 14세 이상 · 이용약관, [필수] 개인정보 처리 · AI 분석, [선택] 탈퇴 후 영상·녹음 보관, [선택] 혜택·이벤트 소식.
import type { ConsentDocument, SignupDecision } from "@/lib/api/v2/types";

/** 화면에서 켠 것: 동의한 문서의 id 와 만 14세 확인(AGE). 아무것도 켜지 않은 채로 시작한다. */
export type Checked = ReadonlySet<string>;
const AGE = "age";

export type ConsentLine = {
  required: boolean;
  label: string;
  documents: ConsentDocument[];
  /** 이 줄이 함께 켜고 끄는 것. 문서 id 이고, 「만 14세 이상」이 든 줄은 AGE 도 든다. */
  checks: string[];
};

/** 가입 화면에서 묻지 않는 선택 문서(개인정보 동의에 들어 있어 기능 안에서 따로 묻는다). 제출에서는 거절로 채운다. */
const DEFERRED_TYPES = ["cloud_voice", "script_split"];
const MARKETING_TYPES = ["marketing_email", "marketing_push"];

const LABEL: Record<string, string> = {
  terms: "만 14세 이상 · 이용약관",
  privacy: "개인정보 처리 · AI 분석",
  retention: "탈퇴 후 영상·녹음 보관",
  post_withdrawal_retention: "탈퇴 후 영상·녹음 보관",
  data_sharing: "영상 데이터 제3자 제공",
};

function lineOf(label: string, documents: ConsentDocument[], required = false): ConsentLine {
  return { required, label, documents, checks: documents.map((d) => d.id) };
}

export function consentLines(documents: readonly ConsentDocument[]): ConsentLine[] {
  const required = documents.filter((d) => d.required);
  const optional = documents.filter((d) => !d.required && !DEFERRED_TYPES.includes(d.type));
  const marketing = optional.filter((d) => MARKETING_TYPES.includes(d.type));
  const privacy = required.find((d) => d.type === "privacy");
  const ai = required.filter((d) => d.type === "ai_analysis");

  const lines: ConsentLine[] = [];
  for (const document of [...required, ...optional.filter((d) => !marketing.includes(d))]) {
    // AI 분석 동의는 개인정보 줄에 묶어 한 번에 받는다.
    if (privacy && ai.includes(document)) continue;
    const bundled = document === privacy ? [document, ...ai] : [document];
    lines.push(lineOf(LABEL[document.type] ?? document.title, bundled, document.required));
  }
  if (marketing.length > 0) lines.push(lineOf("혜택·이벤트 소식 받기", marketing));
  // 이용약관 줄이 만 14세 확인을 함께 켠다. 약관이 없으면 확인만 하는 줄을 맨 앞에 둔다.
  const terms = lines.find((line) => line.documents[0].type === "terms" && line.required);
  if (terms) terms.checks.push(AGE);
  else lines.unshift({ required: true, label: "만 14세 이상이에요", documents: [], checks: [AGE] });
  return lines;
}

export function allChecked(checked: Checked, lines: readonly ConsentLine[]): boolean {
  return lines.every((line) => line.checks.every((id) => checked.has(id)));
}

/** 줄(한 줄이나 「모두 동의하기」의 모든 줄)을 누르면 켜고, 이미 다 켜져 있으면 끈다. */
export function toggle(checked: Checked, lines: readonly ConsentLine[]): Checked {
  const next = new Set(checked);
  const off = allChecked(checked, lines);
  for (const id of lines.flatMap((line) => line.checks)) {
    if (off) next.delete(id);
    else next.add(id);
  }
  return next;
}

/** 필수 문서에 모두 동의하고 만 14세를 확인했으면 제출할 수 있다. */
export function canSubmit(documents: readonly ConsentDocument[], checked: Checked): boolean {
  return checked.has(AGE) && documents.length > 0 && documents.every((d) => !d.required || checked.has(d.id));
}

/** 서버로 보낼 결정. 안 고른 선택 문서(가입 화면에서 뺀 것 포함)는 거절로 채운다. */
export function buildDecisions(documents: readonly ConsentDocument[], checked: Checked): SignupDecision[] {
  return documents.map((d) => ({ document_id: d.id, action: checked.has(d.id) ? "granted" : "declined" }));
}

const RESTART_CODES = [
  "invalid_signup_token",
  "account_exists_with_different_provider",
  "consent_document_outdated",
  "consent_document_not_found",
];

/** 가입 제출이 실패했을 때 화면이 할 일. */
export function signupFailureAction(error: unknown): "restart" | "retry" {
  const { code = "" } = (error ?? {}) as { code?: string };
  return RESTART_CODES.includes(code) ? "restart" : "retry";
}
