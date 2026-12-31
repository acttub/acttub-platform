"use client";

import { queryOptions, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";

import { AppLink } from "@/features/app-download/app-download-button";
import { AppQr, StoreBadges } from "@/features/app-download/store-badges";
import { ConsentMarkdown } from "@/features/consent/consent-markdown";
import { signupUtm } from "@/lib/analytics/signup-utm";
import { fetchMe, fetchProviders, login, signup, type LoginInput } from "@/lib/api/v2/auth";
import { errorMessage } from "@/lib/api/v2/errors";
import type { ConsentDocument } from "@/lib/api/v2/types";
import { clearLoginExpired } from "@/lib/auth/login-expired";
import { getRefreshToken, setMemberTokens, type TokenPair } from "@/lib/auth/token-store";
import { withPageQueries } from "@/lib/react/page-queries";
import { useTask } from "@/lib/react/use-task";

import {
  GOOGLE_WEB_CLIENT_ID,
  kakaoAuthorizeUrl,
  naverAuthorizeUrl,
  peekNext,
  providerLayout,
  rememberNext,
  takeKakaoLogin,
  takeNaverLogin,
  takeNext,
  webProviders,
  type RedirectProvider,
  type WebProvider,
} from "./login-providers";
import {
  allChecked,
  buildDecisions,
  canSubmit,
  consentLines,
  signupFailureAction,
  toggle,
  type Checked,
  type ConsentLine,
} from "./signup-consent";

/**
 * 웹 가입·로그인(SOMA-834). /signup 과 /login 이 같은 흐름을 쓴다 — 제목과 아래 안내만 다르다.
 * 순서: 소셜 선택 → (처음 온 신원이면) 동의 → 가입 완료. 이미 있는 계정이면 바로 next(기본 /account)로 간다.
 * 네이버·카카오에서 돌아온 화면(callback)도 같은 흐름이고, 가입이 필요하면 같은 동의 단계로 이어진다.
 */
type Mode = "login" | "signup";

type Consent = { kind: "consent"; signupToken: string; documents: ConsentDocument[]; provider: WebProvider };
type Step = { kind: "choose" | "done" } | { kind: "busy" | "error"; text: string } | Consent;
type SetStep = (step: Step) => void;

const COPY: Record<Mode, { title: string; lead: string; swap: string; swapHref: string; swapLabel: string }> = {
  signup: {
    title: "액터브 계정 만들기",
    lead: "앱과 같은 계정이에요. 웹에서 만들고\n앱에서 같은 방법으로 로그인하면 돼요.",
    swap: "이미 계정이 있나요?",
    swapHref: "/login",
    swapLabel: "로그인",
  },
  login: {
    title: "로그인",
    lead: "앱에서 쓰던 계정 그대로 로그인해요.",
    swap: "계정이 없나요?",
    swapHref: "/signup",
    swapLabel: "가입하기",
  },
};

/** 토큰을 저장하고(앱 로그인과 같은 자리) 이름을 채운다. */
async function storeSession(pair: TokenPair, provider: WebProvider) {
  clearLoginExpired();
  setMemberTokens(pair, { id: "", email: null, status: "active" }, provider);
  const me = await fetchMe().catch(() => null);
  if (me && getRefreshToken() === pair.refresh_token) {
    const { id, email, status, profile } = me;
    setMemberTokens(pair, { id, email, status, name: profile?.name ?? null }, provider);
  }
}

async function logIn(input: LoginInput, setStep: SetStep) {
  setStep({ kind: "busy", text: "확인하는 중이에요" });
  try {
    const result = await login(input);
    if (result.result === "signup_required") {
      // 웹에서 처음 온 신원이면 로그인 화면에서도 가입 동의로 이어 간다.
      const { signup_token: signupToken, documents } = result;
      setStep({ kind: "consent", signupToken, documents, provider: input.provider });
      return;
    }
    await storeSession(result, input.provider);
    window.location.assign(takeNext());
  } catch (error) {
    setStep({ kind: "error", text: errorMessage(error, "로그인하지 못했어요. 잠시 뒤 다시 시도해 주세요.") });
  }
}

const providersQuery = queryOptions({
  queryKey: ["auth", "providers"],
  queryFn: ({ signal }) => fetchProviders(signal),
  staleTime: 300_000,
});

/** `known` 은 웹 서버가 미리 받은 로그인 방법이다. 없거나 처음부터 다시 할 때는 브라우저가 묻는다. */
export const AuthFlow = withPageQueries(AuthFlowContent);

const TAKE_LOGIN: Record<RedirectProvider, (search: string) => LoginInput | string> = {
  naver: takeNaverLogin,
  kakao: takeKakaoLogin,
};

function AuthFlowContent({ mode, callback, known }: { mode: Mode; callback?: RedirectProvider; known?: string[] }) {
  const [step, setStep] = useState<Step>({ kind: "choose" });
  // 「다른 방법으로」를 펼쳤는지. 로그인에 실패해 처음부터 다시 해도 펼친 채로 둔다.
  const [more, setMore] = useState(false);
  const answer = useQuery({ ...providersQuery, enabled: !callback, initialData: known });
  const router = useRouter();
  const copy = COPY[mode];

  useEffect(() => {
    const { search } = window.location;
    if (!callback) {
      rememberNext(new URLSearchParams(search).get("next") ?? "/account");
      return;
    }
    const input = TAKE_LOGIN[callback](search);
    void Promise.resolve().then(() =>
      typeof input === "string" ? setStep({ kind: "error", text: input }) : logIn(input, setStep),
    );
  }, [callback]);

  /** 처음 화면으로 되돌린다. 제공자에서 돌아온 화면이면 next 를 지키며 원래 화면으로 간다(문서를 새로 열지 않아 출처도 남는다). */
  function restart() {
    if (callback) {
      router.push(`/${mode}?next=${encodeURIComponent(peekNext())}`);
      return;
    }
    setStep({ kind: "choose" });
    void answer.refetch();
  }

  const answered = !answer.isPending;
  // 200 인데 목록이 아닌 답(중간 장비가 끼운 글 등)은 못 받은 것으로 본다.
  const providers = Array.isArray(answer.data) ? webProviders(answer.data) : [];
  // 첫 번째 제공자가 큰 버튼, 나머지는 「다른 방법으로」 아래. 카카오가 있으면 카카오가 맨 앞이고 구글과 함께 접지 않는다(providerLayout).
  const layout = providerLayout(providers);
  const button = (provider: WebProvider, index: number) => {
    const ProviderButton = BUTTONS[provider];
    return <ProviderButton key={provider} big={index === 0} setStep={setStep} />;
  };
  const first = layout.shown.map((provider, index) => button(provider, index));
  const rest = layout.folded.map((provider, index) => button(provider, layout.shown.length + index));
  // 카카오 로그인이 되는 화면에서는 카카오를 앱에서만 된다고 하지 않는다.
  const appOnly = providers.includes("kakao") || callback === "kakao" ? "애플" : "카카오·애플";

  if (step.kind === "consent") return <ConsentStep {...step} setStep={setStep} />;
  if (step.kind === "done") return <DoneStep />;
  return (
    <Panel title={copy.title} lead={copy.lead}>
      <div className="mt-9">
        {step.kind === "choose" && !answered ? (
          <div aria-hidden="true" className="space-y-3">
            <div className="h-14 animate-pulse rounded-2xl bg-[#e5e8eb]" />
            <div className="h-14 animate-pulse rounded-2xl bg-[#e5e8eb]" />
          </div>
        ) : null}
        {step.kind === "choose" && answered ? (
          <div className="space-y-3">
            {first.length > 0 ? first : <p className="text-sm leading-6 text-[#4e5968]">지금은 웹에서 계속할 수 없어요. 앱에서 가입하거나 로그인해 주세요.</p>}
            {rest.length > 0 ? (
              <button
                type="button"
                aria-expanded={more}
                onClick={() => setMore(!more)}
                className="flex w-full items-center gap-3 py-2 text-sm text-[#6b7684]"
              >
                <span className="h-px flex-1 bg-[#e5e8eb]" />
                다른 방법으로 {more ? "▴" : "▾"}
                <span className="h-px flex-1 bg-[#e5e8eb]" />
              </button>
            ) : null}
            {more ? rest : null}
          </div>
        ) : null}
        {step.kind === "busy" ? (
          <p role="status" className="text-base font-semibold text-[#4e5968]">{step.text}</p>
        ) : null}
        {step.kind === "error" ? (
          <div role="alert" className="space-y-3">
            <p className="text-base leading-7 text-[#191f28]">{step.text}</p>
            <button type="button" onClick={restart} className="font-semibold text-[#3182f6]">처음부터 다시 하기</button>
          </div>
        ) : null}
      </div>

      <p className="mt-9 text-center text-[15px] text-[#4e5968]">
        {copy.swap}{" "}
        <Link href={copy.swapHref} className="font-bold text-[#3182f6]">{copy.swapLabel}</Link>
      </p>
      <p className="mt-3 text-center text-sm text-[#8b95a1]">
        {appOnly} 로그인은 지금은 앱에서만 돼요.
      </p>
    </Panel>
  );
}

/** 단계마다 같은 머리(큰 제목과 짧은 설명)를 둔다. */
function Panel({ title, lead, width = "max-w-[400px]", children }: { title: string; lead: string; width?: string; children: React.ReactNode }) {
  return (
    <div className={`w-full ${width}`}>
      <h1 className="text-[32px] font-black leading-[1.3] tracking-[-0.03em] text-[#191f28]">{title}</h1>
      <p className="mt-4 whitespace-pre-line text-base leading-[1.7] text-[#4e5968]">{lead}</p>
      {children}
    </div>
  );
}

type ButtonProps = { big: boolean; setStep: SetStep };

/** 이 탭을 제공자 인가 화면으로 보낸다. 돌아오면 /auth/<제공자>/web 이 이어받는다. */
async function leaveFor(name: string, authorizeUrl: () => Promise<string>, setStep: SetStep) {
  setStep({ kind: "busy", text: `${name}로 이동하는 중이에요` });
  window.location.assign(await authorizeUrl());
}

/** 카카오 로그인 버튼은 노란색(#FEE500) 바탕에 검은 글자와 말풍선 심벌이다(카카오 디자인 가이드). 있으면 늘 맨 앞 큰 버튼이다. */
function KakaoButton({ setStep }: ButtonProps) {
  return (
    <button
      type="button"
      onClick={() => void leaveFor("카카오", () => kakaoAuthorizeUrl(window.location.origin), setStep)}
      className="flex h-14 w-full items-center justify-center gap-2 rounded-2xl bg-[#fee500] font-bold text-[#191919]"
    >
      <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" className="shrink-0">
        <path
          fill="#191919"
          d="M12 3C6.48 3 2 6.58 2 11c0 2.84 1.87 5.33 4.68 6.75l-.95 3.5a.4.4 0 0 0 .6.43L10.4 19.1c.52.06 1.05.1 1.6.1 5.52 0 10-3.58 10-8S17.52 3 12 3z"
        />
      </svg>
      카카오로 계속하기
    </button>
  );
}

function NaverButton({ big, setStep }: ButtonProps) {
  return (
    <button
      type="button"
      onClick={() => void leaveFor("네이버", () => naverAuthorizeUrl(window.location.origin), setStep)}
      className={`flex h-14 w-full items-center justify-center gap-2 rounded-2xl font-bold ${big ? "bg-[#03c75a] text-white" : "bg-white text-[#191f28] ring-1 ring-[#e5e8eb]"}`}
    >
      <span className={`flex h-6 w-6 items-center justify-center rounded text-sm font-black ${big ? "bg-white text-[#03c75a]" : "bg-[#03c75a] text-white"}`} aria-hidden="true">N</span>
      네이버로 계속하기
    </button>
  );
}

type GoogleId = { initialize: (options: object) => void; renderButton: (box: HTMLElement, options: object) => void };
const googleId = () => (window as { google?: { accounts?: { id?: GoogleId } } }).google?.accounts?.id;

/** 버튼은 구글 스크립트가 그린다. */
function GoogleButton({ setStep }: ButtonProps) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const box = ref.current!;
    async function draw() {
      if (!googleId()) {
        await new Promise((resolve, reject) => {
          const script = document.createElement("script");
          Object.assign(script, { src: "https://accounts.google.com/gsi/client", async: true, onload: resolve, onerror: reject });
          document.head.appendChild(script);
        });
      }
      const google = googleId()!;
      google.initialize({
        client_id: GOOGLE_WEB_CLIENT_ID,
        callback: ({ credential }: { credential?: string }) => {
          if (credential) void logIn({ provider: "google", id_token: credential }, setStep);
        },
      });
      google.renderButton(box, { type: "standard", theme: "outline", size: "large", text: "continue_with", shape: "rectangular", width: 360, locale: "ko" });
    }
    draw().catch(() => setStep({ kind: "error", text: "구글 로그인을 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요." }));
  }, [setStep]);

  return <div ref={ref} className="flex min-h-12 justify-center" />;
}

const BUTTONS: Record<WebProvider, (props: ButtonProps) => React.ReactNode> = {
  kakao: KakaoButton,
  google: GoogleButton,
  naver: NaverButton,
};

function ConsentStep({ signupToken, documents, provider, setStep }: Consent & { setStep: SetStep }) {
  const lines = consentLines(documents);
  // 선택 항목은 처음에 모두 꺼져 있다.
  const [checked, setChecked] = useState<Checked>(new Set());
  const [open, setOpen] = useState<string | null>(null);
  const submit = useTask(async () => {
    try {
      const pair = await signup(signupToken, buildDecisions(documents, checked), signupUtm());
      await storeSession(pair, provider);
      setStep({ kind: "done" });
    } catch (error) {
      if (signupFailureAction(error) === "retry") throw error;
      setStep({ kind: "error", text: "가입 정보가 바뀌었어요. 처음부터 다시 해 주세요." });
    }
  }, "가입하지 못했어요. 잠시 뒤 다시 시도해 주세요.");

  const checkbox = (lines: ConsentLine[], className: string, label: React.ReactNode) => {
    const on = allChecked(checked, lines);
    return (
      <button
        type="button"
        role="checkbox"
        aria-checked={on}
        onClick={() => setChecked(toggle(checked, lines))}
        className={`flex items-center gap-3 text-left text-[#191f28] ${className}`}
      >
        <span
          aria-hidden="true"
          className={`flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-sm font-black ${on ? "bg-[#3182f6] text-white" : "bg-[#f2f4f6] text-transparent ring-1 ring-[#e5e8eb]"}`}
        >
          ✓
        </span>
        {label}
      </button>
    );
  };

  return (
    <Panel title="약관에 동의해 주세요" lead="동의하면 바로 계정이 만들어져요." width="max-w-[440px]">
      {checkbox(lines, "mt-8 w-full border-b border-[#e5e8eb] pb-4 text-lg font-extrabold", "모두 동의하기")}
      <ul className="divide-y divide-[#f2f4f6]">
        {lines.map((line) => {
          const [key] = line.checks;
          const expanded = open === key;
          return (
            <li key={key} className="py-4">
              <div className="flex items-center gap-3">
                {checkbox([line], "flex-1 text-[15px] leading-6", (
                  <span>
                    <span className={`font-bold ${line.required ? "text-[#3182f6]" : "text-[#8b95a1]"}`}>[{line.required ? "필수" : "선택"}]</span>{" "}
                    {line.label}
                  </span>
                ))}
                {line.documents.length > 0 ? (
                  <button
                    type="button"
                    aria-expanded={expanded}
                    onClick={() => setOpen(expanded ? null : key)}
                    className="shrink-0 text-sm font-semibold text-[#8b95a1] underline underline-offset-2"
                  >
                    {expanded ? "접기" : "보기"}
                  </button>
                ) : null}
              </div>
              {expanded ? (
                <div className="mt-3 max-h-64 space-y-3 overflow-y-auto rounded-2xl bg-[#f9fafb] p-4 text-sm leading-6 text-[#4e5968]">
                  {line.documents.map((d) => (
                    <section key={d.id}>
                      <h2 className="font-bold text-[#191f28]">{d.title}</h2>
                      <ConsentMarkdown source={d.body} />
                    </section>
                  ))}
                </div>
              ) : null}
            </li>
          );
        })}
      </ul>

      {submit.error ? <p role="alert" className="mt-4 text-sm leading-6 text-[#f04452]">{submit.error}</p> : null}
      <button
        type="button"
        disabled={!canSubmit(documents, checked) || submit.busy}
        onClick={() => void submit.run()}
        className="mt-6 h-14 w-full rounded-2xl bg-[#3182f6] text-[17px] font-bold text-white disabled:bg-[#e5e8eb] disabled:text-[#8b95a1]"
      >
        {submit.busy ? "계정을 만드는 중이에요" : "동의하고 가입하기"}
      </button>
    </Panel>
  );
}

function DoneStep() {
  return (
    <Panel title="가입이 끝났어요" lead="앱을 열고 같은 방법으로 로그인하면 돼요.">
      <AppLink
        surface="landing_hero"
        className="mt-8 flex h-14 w-full items-center justify-center rounded-2xl bg-[#3182f6] text-[17px] font-bold text-white"
      >
        앱 열기 · 무료로 설치
      </AppLink>
      <div className="mt-8 hidden items-center gap-4 lg:flex">
        <AppQr size={96} />
        <p className="text-sm leading-6 text-[#6b7684]">휴대폰 카메라로 찍으면
          <br />설치 화면으로 가요.</p>
      </div>
      <StoreBadges surface="landing_hero" className="mt-6 lg:hidden" />
      <p className="mt-8 text-[15px]">
        <Link href="/account" className="font-bold text-[#3182f6]">내 계정 보기</Link>
      </p>
    </Panel>
  );
}
