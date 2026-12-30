"use client";

import { useState } from "react";
import { BUSINESS_INFO } from "@/features/business-info/business-info";
import {
  INQUIRY_BODY_MAX,
  INQUIRY_BODY_MIN,
  INQUIRY_CATEGORY,
  INQUIRY_TYPES,
  type InquiryType,
} from "@/features/help/help-content";
import { submitInquiry } from "@/lib/api/v2/support";
import { ApiError } from "@/lib/api/v2/errors";
import { useTask } from "@/lib/react/use-task";

// 메일 앱 주소가 너무 길면 일부 앱이 열지 못한다. 본문은 이만큼만 싣는다.
const MAILTO_BODY_MAX = 1500;

/** 고쳐서 다시 보낼 수 있는 실패. 그 밖의 실패에는 메일 주소를 함께 보여 준다. */
const RETRY_MESSAGE: Record<number, string> = {
  422: "이메일 주소와 내용을 다시 확인해 주세요.",
  429: "문의가 많이 몰렸어요. 잠시 뒤 다시 보내 주세요.",
};
const UNSENT = "지금은 보내지 못했어요. 잠시 뒤 다시 보내거나 ";

const FIELD =
  "mt-2 w-full rounded-2xl bg-white px-4 py-3 text-base ring-1 ring-[#e5e8eb] focus:outline-none focus:ring-2 focus:ring-[#3182f6]";

/** 로그인 없이도 보낼 수 있는 문의 양식. 보내지 못하면 메일 주소를 함께 보여 준다. */
export function ContactForm() {
  const [type, setType] = useState<InquiryType>(INQUIRY_TYPES[0]);
  const [typedEmail, setEmail] = useState("");
  const [typedBody, setBody] = useState("");
  const [sent, setSent] = useState(false);
  const [email, body] = [typedEmail.trim(), typedBody.trim()];
  const ready =
    email.includes("@") && body.length >= INQUIRY_BODY_MIN && body.length <= INQUIRY_BODY_MAX;
  const { busy, error, run } = useTask(
    async () => {
      await submitInquiry({ category: INQUIRY_CATEGORY[type], email, body });
      setSent(true);
    },
    (cause) => (cause instanceof ApiError && RETRY_MESSAGE[cause.status]) || UNSENT,
  );

  function submit(event: React.FormEvent) {
    event.preventDefault();
    if (ready) void run();
  }

  if (sent) {
    return (
      <div role="status" className="mt-8 rounded-2xl bg-white p-6 ring-1 ring-[#e5e8eb]">
        <p className="text-lg font-bold">문의를 받았어요</p>
        <p className="mt-2 text-base leading-7 text-[#4e5968]">
          {email} 주소로 답장을 보내 드릴게요.
        </p>
      </div>
    );
  }

  const text = `회신 이메일: ${email}\n\n${body}`;
  const mailBody =
    text.length > MAILTO_BODY_MAX
      ? `${text.slice(0, MAILTO_BODY_MAX)}\n…(이어지는 내용은 붙여 넣어 주세요)`
      : text;
  const mailto = `mailto:${BUSINESS_INFO.email}?subject=${encodeURIComponent(`[Acttub] ${type}`)}&body=${encodeURIComponent(mailBody)}`;

  return (
    <form onSubmit={submit} className="mt-8 space-y-5">
      <label className="block text-sm font-bold">
        유형
        <select
          value={type}
          onChange={(e) => setType(e.target.value as InquiryType)}
          className={FIELD}
        >
          {INQUIRY_TYPES.map((t) => (
            <option key={t}>{t}</option>
          ))}
        </select>
      </label>
      <label className="block text-sm font-bold">
        회신 이메일
        <input
          type="email"
          required
          value={typedEmail}
          onChange={(e) => setEmail(e.target.value)}
          placeholder="answer@example.com"
          className={FIELD}
        />
      </label>
      <label className="block text-sm font-bold">
        내용
        <textarea
          required
          rows={7}
          maxLength={INQUIRY_BODY_MAX}
          value={typedBody}
          onChange={(e) => setBody(e.target.value)}
          placeholder="어떤 화면에서 무엇을 하다가 생긴 일인지 적어 주세요"
          className={FIELD}
        />
        <span className="mt-1 block text-right text-xs font-normal text-[#8b95a1]">
          {body.length < INQUIRY_BODY_MIN
            ? `${INQUIRY_BODY_MIN}자 이상 적어 주세요`
            : `${body.length}/${INQUIRY_BODY_MAX}`}
        </span>
      </label>
      <button
        type="submit"
        disabled={!ready || busy}
        className="w-full rounded-2xl bg-[#3182f6] py-3.5 font-bold text-white disabled:bg-[#d1d6db]"
      >
        {busy ? "보내는 중이에요" : "문의 보내기"}
      </button>
      {error && (
        <p
          role="alert"
          className={`text-sm leading-6 ${error === UNSENT ? "text-[#4e5968]" : "text-[#f04452]"}`}
        >
          {error}
          {error === UNSENT && (
            <>
              <a
                href={mailto}
                className="font-semibold text-[#3182f6] underline underline-offset-2"
              >
                {BUSINESS_INFO.email}
              </a>{" "}
              주소로 메일을 보내 주세요.
            </>
          )}
        </p>
      )}
    </form>
  );
}
