// 랜딩(/). 이 브라우저에서 연습하던 게스트도 랜딩을 그대로 보고, 첫 화면 링크만 「이어서 연습하기」로 바뀐다.
// 광고로 들어온 UTM 은 연습으로 가는 링크에 실린다.
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react, window } from "./mount-probe.mjs";
import { navigation, resetNavigation } from "./fixtures/features-next-shims.mjs";

const { act, cleanup, fireEvent, render, screen, within } = await import("@testing-library/react");
const { default: LandingClient } = await import("../src/app/landing-client.tsx");
const { default: LandingPage, metadata } = await import("../src/app/page.tsx");
const { SITE_NAV } = await import("../src/features/site/site-chrome.tsx");
const { clearTokens, setTokens } = await import("../src/lib/auth/token-store.ts");

class FakeIntersectionObserver {
  static all = [];
  constructor(callback) {
    this.callback = callback;
    this.targets = [];
    FakeIntersectionObserver.all.push(this);
  }
  observe(target) {
    this.targets.push(target);
  }
  unobserve(target) {
    this.targets = this.targets.filter((t) => t !== target);
  }
  disconnect() {
    this.targets = [];
  }
}

function intersect(element, isIntersecting) {
  act(() => {
    for (const observer of FakeIntersectionObserver.all) {
      if (observer.targets.includes(element)) {
        observer.callback([{ target: element, isIntersecting }]);
      }
    }
  });
}

function visit(search) {
  window.history.replaceState(null, "", `/${search}`);
}

beforeEach(() => {
  FakeIntersectionObserver.all = [];
  globalThis.IntersectionObserver = FakeIntersectionObserver;
  resetNavigation("/");
  clearTokens();
  visit("");
});

afterEach(() => {
  cleanup();
  clearTokens();
  delete globalThis.IntersectionObserver;
});

test("처음 온 사람은 홈에 머물고, 로그인과 앱 받기 링크와 운영 창구를 본다", () => {
  render(react.createElement(LandingClient));

  assert.deepEqual(navigation.pushed, []);
  // 웹에는 연습 화면이 없다. 첫 화면에는 「계정이 있나요? 로그인」만 있다.
  assert.equal(screen.queryByRole("link", { name: "웹에서 먼저 해 보기 →" }), null);
  assert.equal(screen.queryAllByRole("link", { name: "웹에서 해 보기" }).length, 0);
  const hero = window.document.getElementById("hero");
  assert.equal(within(hero).getByRole("link", { name: "로그인" }).getAttribute("href"), "/login");
  // 데스크톱 브라우저라 기기를 못 가린다. 두 스토어를 다 보여 주는 /app 으로 보낸다.
  assert.equal(screen.getByRole("link", { name: "앱 받기", hidden: true }).getAttribute("href"), "/app");
  // 첫 화면 주 버튼은 앱 설치다(SOMA-1087). 웹 체험 카드는 없다.
  assert.equal(within(hero).getByRole("link", { name: "앱 열기 · 무료로 설치", hidden: true }).getAttribute("href"), "/app");
  assert.equal(within(hero).queryByRole("link", { name: "바로 시작" }), null);
  assert.equal(within(hero).queryByRole("link", { name: "영상 올리기" }), null);
  assert.ok(within(hero).getByText("휴대폰 카메라로 찍으면 설치 화면으로 가요"));
  assert.ok(!hero.textContent.includes("설치 없이"));
  assert.deepEqual(
    ["앱에서 코칭 받기", "앱에서 리딩하기", "앱에서 참여하기"].map((name) =>
      screen.getByRole("link", { name }).getAttribute("href"),
    ),
    ["/app", "/app", "/app"],
  );
  // 운영 창구: 고객센터·요금·로그인이 머리에 있고, 바닥에 문의하기·계정 삭제가 있다.
  assert.ok(screen.getAllByRole("link", { name: "고객센터" }).every((a) => a.getAttribute("href") === "/help"));
  const header = window.document.querySelector("header");
  assert.equal(within(header).getByRole("link", { name: "요금" }).getAttribute("href"), "/pricing");
  assert.equal(within(header).getByRole("link", { name: "로그인" }).getAttribute("href"), "/login");
  assert.equal(screen.getByRole("link", { name: "계정 삭제" }).getAttribute("href"), "/account#delete");
  assert.ok(screen.getAllByRole("link", { name: "문의하기" }).some((a) => a.getAttribute("href") === "/help/contact"));
  assert.ok(screen.getAllByRole("img", { name: "앱 설치 QR 코드", hidden: true }).every((img) => img.getAttribute("src").includes("app-qr.svg")));
  assert.equal(
    screen.getAllByRole("link", { name: "acttub0527@gmail.com" })[0].getAttribute("href"),
    "mailto:acttub0527@gmail.com",
  );
});

test("게스트가 ?intro=1 이나 소개 링크(#coaching)로 들어와도 홈을 그대로 보여 준다", () => {
  setTokens({ access_token: "guest-access", refresh_token: "guest-refresh" });
  for (const url of ["/?intro=1", "/#coaching"]) {
    window.history.replaceState(null, "", url);
    render(react.createElement(LandingClient));
    assert.deepEqual(navigation.pushed, []);
    cleanup();
  }
  window.history.replaceState(null, "", "/");
});

test("예전 ?intro=1 주소로 들어오면 주소창에서 intro 만 지우고 utm·해시는 남긴다", () => {
  window.history.replaceState(null, "", "/?intro=1&utm_source=insta&utm_campaign=c1#reading");
  render(react.createElement(LandingClient));
  assert.equal(
    `${window.location.pathname}${window.location.search}${window.location.hash}`,
    "/?utm_source=insta&utm_campaign=c1#reading",
  );
  cleanup();

  window.history.replaceState(null, "", "/?utm_source=insta");
  render(react.createElement(LandingClient));
  assert.equal(window.location.search, "?utm_source=insta");
  cleanup();
  window.history.replaceState(null, "", "/");
});

test("머리 메뉴는 요금·블로그만 둔다", () => {
  assert.deepEqual(
    SITE_NAV.map((item) => [item.label, item.href]),
    [
      ["요금", "/pricing"],
      ["블로그", "/blog"],
    ],
  );
});

test("로고와 바닥의 기능 링크는 intro 없이 홈과 그 구간을 가리킨다", () => {
  render(react.createElement(LandingClient));
  assert.ok(screen.getAllByRole("link", { name: "ACTTUB 홈" }).every((a) => a.getAttribute("href") === "/"));
  for (const [label, href] of [["대본 리딩", "/#reading"], ["연기 코칭", "/#coaching"], ["챌린지", "/#challenge"]]) {
    assert.ok(screen.getAllByRole("link", { name: label }).some((a) => a.getAttribute("href") === href), label);
  }
  assert.equal(window.document.querySelector('a[href*="intro="]'), null);
});

test("기능 셋은 고정 없이 글과 휴대폰이 나란히 흐르고, 처음부터 보인다", () => {
  render(react.createElement(LandingClient));
  // 나타나기 효과(data-reveal·html.reveal-ready)와 스크롤 뒤 구간 맞춤(data-snap)은 없앴다(2026-11-27 QA).
  assert.equal(window.document.querySelector("[data-reveal], [data-snap]"), null);
  assert.equal(window.document.documentElement.classList.contains("reveal-ready"), false);
  for (const [id, alt] of [
    ["coaching", "앱의 연습 노트 화면"],
    ["reading", "앱의 대본 리딩 화면"],
    ["challenge", "앱의 챌린지 화면"],
  ]) {
    const section = window.document.getElementById(id);
    assert.equal(section.tagName, "SECTION");
    assert.ok(within(section).getByRole("img", { name: alt }));
  }
  assert.equal(window.document.querySelector("[data-scene]"), null);
});

test("첫 화면이 헤더 밑으로 들어가면 아래 고정 다운로드 바가 나타난다", () => {
  render(react.createElement(LandingClient));
  const hero = window.document.getElementById("hero");
  const bar = () => screen.getByText("iOS · Android 무료").closest("[aria-hidden]");

  assert.equal(bar().getAttribute("aria-hidden"), "true");
  intersect(hero, false);
  assert.equal(bar().getAttribute("aria-hidden"), "false");
  intersect(hero, true);
  assert.equal(bar().getAttribute("aria-hidden"), "true");
});

test("앱 다운로드 버튼과 스토어 배지를 누르면 자리와 스토어 이름만 GA4 로 간다", () => {
  const events = [];
  window.gtag = (...args) => events.push(args);
  try {
    const { container } = render(react.createElement(LandingClient));
    // 화면을 연 것만으로는 아무것도 보내지 않는다.
    assert.deepEqual(events, []);

    fireEvent.click(container.querySelector('a[data-app-download="landing_hero"][data-app-download-store="app_store"]'));
    fireEvent.click(container.querySelector('a[data-app-download="landing_cta"][data-app-download-store="google_play"]'));
    fireEvent.click(screen.getByRole("link", { name: "앱에서 코칭 받기" }));

    assert.deepEqual(events, [
      ["event", "app_download_click", { surface: "landing_hero", store: "app_store", transport_type: "beacon" }],
      ["event", "app_download_click", { surface: "landing_cta", store: "google_play", transport_type: "beacon" }],
      ["event", "app_download_click", { surface: "landing_app_section", store: "auto", transport_type: "beacon" }],
    ]);
  } finally {
    delete window.gtag;
  }
});

test("태그가 아직 없으면 다운로드 클릭을 바로 보내지 않고 오류도 내지 않는다", () => {
  const { container } = render(react.createElement(LandingClient));
  assert.doesNotThrow(() => fireEvent.click(container.querySelector("a[data-app-download]")));
  assert.equal(window.gtag, undefined);
});

test("랜딩 페이지는 검색엔진용 구조화 데이터를 싣고 주소를 / 로 알린다", () => {
  const { container } = render(react.createElement(LandingPage));

  const types = [...container.querySelectorAll('script[type="application/ld+json"]')].map(
    (script) => JSON.parse(script.textContent)["@type"],
  );
  assert.deepEqual(types, ["WebSite", "MobileApplication", "MobileApplication", "Organization"]);
  assert.equal(metadata.alternates.canonical, "/");
});
