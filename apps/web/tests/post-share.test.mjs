import assert from "node:assert/strict";
import { test } from "node:test";

import "./ts-module-loader.mjs";
import "./dom-setup.mjs";
import "./fixtures/features-next-shims.mjs";

const { render, cleanup, screen } = await import("@testing-library/react");
const { default: page, metadata } = await import("../src/app/post/[id]/page.tsx");
const { openInAppTarget } = await import("../src/features/site/open-in-app.ts");
const id = "6f1c2d8e-3b1a-4c55-9a7e-0b2f4d6a8c10";
const post = (id) => page({ params: Promise.resolve({ id }) });

test("회원 전용 글을 조회하지 않고 공통 안내와 앱 열기만 보여 준다", async (t) => {
  const fetch = t.mock.method(globalThis, "fetch", async () => new Response());
  t.after(cleanup);
  for (const value of [id, id.toUpperCase()]) {
    render(await post(value));
    assert.ok(screen.getByRole("heading", { name: "액터브 게시판 글이에요" }));
    assert.ok(screen.getByText("글은 앱에서 볼 수 있어요"));
    assert.ok(screen.getByText("앱이 없으면 스토어로 이동해요"));
    assert.equal(screen.getByRole("link", { name: "앱에서 보기" }).getAttribute("href"), "/app");
    assert.ok(!document.body.textContent.includes(value));
    cleanup();
  }
  assert.equal(fetch.mock.callCount(), 0);
  assert.deepEqual(metadata.robots, { index: false, follow: false });
  for (const card of [metadata.openGraph, metadata.twitter]) {
    assert.equal(card.title, "액터브 게시판 글이에요");
    assert.equal(card.description, "글은 앱에서 볼 수 있어요");
  }
  assert.deepEqual(metadata.openGraph.images, ["/opengraph-image"]);
});

test("잘못된 글 번호는 앱 받기로 보낸다", async () => {
  for (const value of ["bad", id + "?comment=1", id + "/more", "g" + id.slice(1)]) {
    await assert.rejects(post(value), { href: "/app" });
  }
});

test("글 번호만 앱에 넘기고 스토어 이동 경로는 참여작과 구분한다", () => {
  const target = (os) => openInAppTarget(os, id, "https://acttub.com", "?comment=1", "post_share");
  assert.deepEqual(target("ios"), { href: `actingapp://community-post?id=${id}`, fallback: "/go/ios/post_share" });
  assert.equal(target("android").href, `intent://community-post?id=${id}#Intent;scheme=actingapp;package=com.acttub.app;S.browser_fallback_url=https%3A%2F%2Facttub.com%2Fgo%2Fandroid%2Fpost_share;end`);
  assert.deepEqual(target(null), { href: "/app", fallback: null });
});
