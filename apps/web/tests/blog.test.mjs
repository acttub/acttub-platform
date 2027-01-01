import assert from "node:assert/strict";
import { test } from "node:test";

import "./ts-module-loader.mjs";

const posts = await import("../src/features/blog/posts.ts");
const { filterByCategory } = await import("../src/features/blog/types.ts");
const { JSDOM } = await import("jsdom");
const { loadBlogPost, loadBlogSummaries } = await import("../src/lib/api/v2/blog.ts");
const { renderToStaticMarkup } = await import("react-dom/server");
const { createElement } = await import("react");
const { MarkdownView } = await import("../src/features/blog/markdown-view.tsx");

const apiItem = (over = {}) => ({
  slug: "hello", title: "안녕", summary: "요약", category: "news",
  cover_image_url: null, published_at: "2099-10-30T01:00:00Z", reading_minutes: 3, ...over,
});
const json = (status, body) => async () => new Response(JSON.stringify(body), { status });

test("내장 글: 가이드 8편이 slug·분류·날짜를 갖고 입시 글만 admissions 다", () => {
  assert.equal(posts.BUILTIN_POSTS.length, 8);
  for (const post of posts.BUILTIN_POSTS) {
    assert.match(post.slug, /^[a-z0-9-]+$/);
    assert.match(post.publishedAt, /^\d{4}-\d{2}-\d{2}$/);
    assert.ok(["practice", "admissions"].includes(post.category));
    assert.equal(post.body.kind, "guide");
  }
});

test("API 요약 변환: 필수값이 틀리면 버린다", () => {
  assert.equal(posts.parseApiSummary(apiItem()).coverImageUrl, null);
  assert.equal(posts.parseApiSummary(apiItem({ category: "x" })), null);
  assert.equal(posts.parseApiSummary(apiItem({ published_at: "bad" })), null);
  assert.equal(posts.parseApiSummary(null), null);
});

test("병합: slug 충돌이면 API 가 이기고 최신순이다", () => {
  const dup = posts.BUILTIN_POSTS[0].slug;
  const merged = posts.mergeSummaries([
    posts.parseApiSummary(apiItem({ slug: dup, title: "API 판", published_at: "2020-01-01T00:00:00Z" })),
    posts.parseApiSummary(apiItem()),
  ]);
  assert.equal(merged.length, posts.BUILTIN_POSTS.length + 1);
  assert.equal(merged.find((p) => p.slug === dup).title, "API 판");
  assert.equal(merged[0].slug, "hello");
});

test("분류 필터와 관련 글", () => {
  const all = posts.mergeSummaries([]);
  const admissions = filterByCategory(all, "admissions");
  assert.ok(admissions.length > 0 && admissions.every((p) => p.category === "admissions"));
  const rel = posts.relatedPosts(all[0], all);
  assert.ok(rel.length <= 3 && rel.every((p) => p.slug !== all[0].slug && p.category === all[0].category));
});

test("목록 API 실패(네트워크·404·500·모양 오류)는 내장 글만 남긴다", async () => {
  const origin = "http://x";
  for (const fetcher of [
    async () => { throw new Error("down"); },
    json(404, { detail: "nope" }),
    json(500, {}),
    json(200, { items: "bad" }),
  ]) {
    const result = await loadBlogSummaries({ fetcher, origin });
    assert.equal(result.length, posts.BUILTIN_POSTS.length);
  }
  const ok = await loadBlogSummaries({ fetcher: json(200, { items: [apiItem(), { bad: 1 }] }), origin });
  assert.equal(ok.length, posts.BUILTIN_POSTS.length + 1);
});

test("상세: API 우선, 404/실패면 내장 글, 둘 다 없고 404 면 null", async () => {
  const origin = "http://x";
  const full = { ...apiItem(), author_name: "우영", body_markdown: "본문", app_cta: "reading" };
  const fromApi = await loadBlogPost("hello", { fetcher: json(200, full), origin });
  assert.equal(fromApi.appCta, "reading");
  assert.equal(fromApi.body.kind, "markdown");
  const builtin = posts.BUILTIN_POSTS[0].slug;
  assert.equal((await loadBlogPost(builtin, { fetcher: json(404, {}), origin })).body.kind, "guide");
  assert.equal(await loadBlogPost("nothing", { fetcher: json(404, {}), origin }), null);
  assert.equal((await loadBlogPost(builtin, { fetcher: json(500, {}), origin })).body.kind, "guide");
  const badCta = await loadBlogPost("hello", { fetcher: json(200, { ...full, app_cta: "zzz" }), origin });
  assert.equal(badCta.appCta, "none");
});

test("상세: 잠깐 못 읽은 글은 없는 글로 보지 않고 던진다", async () => {
  const failures = [json(429, {}), json(500, {}), json(503, {}), json(200, { slug: "hello" }), async () => { throw new Error("x"); }];
  for (const fetcher of failures) await assert.rejects(loadBlogPost("hello", { fetcher, origin: "http://api.test" }));
});

test("상세: 글 주소가 될 수 없는 값은 서버에 묻지 않고 없는 글로 본다", async () => {
  const fetcher = async () => assert.fail("묻지 않아야 한다");
  for (const slug of ["Hello", "a_b", "-a", "a/b", "%EA%B0%80"]) assert.equal(await loadBlogPost(slug, { fetcher, origin: "http://api.test" }), null);
});

const renderBody = (markdown) => renderToStaticMarkup(createElement(MarkdownView, { markdown }));
const article = (markdown) => JSDOM.fragment(renderBody(markdown));

test("마크다운: 공개 글의 소제목과 한 줄 바꿈을 보존한다", () => {
  const body = article("## 소제목\n문단 **굵게** 와 *기울임*\n이어짐");
  assert.equal(body.querySelector("h2").textContent, "소제목");
  assert.equal(body.querySelector("p").textContent, "문단 굵게 와 기울임 이어짐");
  assert.equal(body.querySelector("strong").textContent, "굵게");
  assert.equal(body.querySelector("em").textContent, "기울임");
});

test("마크다운: 주소와 그림 설명은 그대로 두고 외부 링크만 새 창에서 연다", () => {
  const body = article('[더 보기](/app) [메일](mailto:hello@example.test) [절](#here) [**밖**](https://a.example/*b*) ![그림 "설명"](/v2/blog/images/x.png?a=1&b=2)');
  const links = [...body.querySelectorAll("a")];
  assert.deepEqual(links.map((a) => a.getAttribute("href")), ["/app", "mailto:hello@example.test", "#here", "https://a.example/*b*"]);
  assert.deepEqual(links.map((a) => a.target), ["", "", "", "_blank"]);
  assert.equal(links[3].rel, "noopener noreferrer nofollow");
  assert.equal(links[3].querySelector("strong").textContent, "밖");
  const image = body.querySelector("img");
  assert.equal(image.getAttribute("src"), "/v2/blog/images/x.png?a=1&b=2");
  assert.equal(image.alt, '그림 "설명"');
  assert.equal(image.getAttribute("loading"), "lazy");
});

test("마크다운: 원문 HTML과 거절한 링크·그림은 글자로만 남는다", () => {
  const source = '<script>alert(1)</script> <img src=x onerror=alert(1)> <svg onload="alert(1)"> [나쁨](javascript:alert(1)) ![x](javascript:alert(2))';
  const raw = article(source);
  assert.equal(raw.textContent, source);
  assert.equal(raw.querySelector("script, svg, img, a"), null);
  for (const url of ["JavaScript:1", "data:text/html,x", "//evil.example", "foo", "https://a.example/\u0001", "java&#x73;cript:1"]) {
    const text = `[링크](${url}) ![그림](${url})`;
    assert.equal(article(text).textContent, text);
  }
  const body = article('![x" onerror="a](/safe) [x](https://a.example/"onclick="x)');
  assert.equal(body.querySelector("img").alt, 'x" onerror="a');
  assert.equal(body.querySelector("[onerror], [onclick]"), null);
});

test("마크다운: 허용하지 않은 문법은 그대로 읽고 코드 안의 문법은 풀지 않는다", () => {
  const text = "__밑줄__ ~~취소~~ <https://example.test> &lt; &#60; https://example.test";
  assert.equal(article(text).textContent, text);
  const body = article("`**강조**`\n\n```html\n<a href='x'>\n  들여쓰기\n```");
  assert.equal(body.querySelector("p code").textContent, "**강조**");
  assert.equal(body.querySelector("pre code").textContent, "<a href='x'>\n  들여쓰기");
  assert.equal(body.querySelector("a, strong"), null);
});
