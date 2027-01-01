// 실행: node --test deploy/monitoring/sentry-slack/worker.test.mjs
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { test } from "node:test";
import worker, { toSlack } from "./worker.js";

const env = { RELAY_TOKEN: "secret", SENTRY_CLIENT_SECRET: "cs", SLACK_BOT_TOKEN: "xoxb-t", SLACK_CHANNEL_PROD: "C_PROD", SLACK_CHANNEL_DEV: "C_DEV" };
const event = {
  project: 4511874784231424,
  level: "error",
  culprit: "com.acttub.Foo in bar",
  web_url: "https://acttub.sentry.io/issues/1/events/abc/",
  title: "ApiException: a<b",
  environment: "prod",
  user: { email: "x@y.z" },
};
const alertBody = (e, rule) => JSON.stringify({ action: "triggered", data: { event: e, triggered_rule: rule } });
const body = alertBody(event, "운영 처음 남");
const sign = (b, secret = "cs") => createHmac("sha256", secret).update(b).digest("hex");
const post = (path, b, headers) => worker.fetch(new Request(`https://r.test/${path}`, { method: "POST", body: b, headers }), env);
const postAlert = (b) => post("secret", b, { "sentry-hook-signature": sign(b), "sentry-hook-resource": "event_alert" });

let sent;
const slackOk = () => Response.json({ ok: true });
globalThis.fetch = async (url, init) => ((sent = { url, init, body: JSON.parse(init.body) }), slackOk());

test("운영 이슈를 라벨·링크와 함께 바꾸고 이벤트 본문은 뺀다", () => {
  const { text } = toSlack(event, "운영 계속 남");
  assert.match(text, /^\*\[운영 · 계속 남\]\* acttub-api · error/);
  assert.match(text, /<https:\/\/acttub\.sentry\.io\/issues\/1\/events\/abc\/\|ApiException: a&lt;b>/);
  assert.doesNotMatch(text, /x@y\.z/);
});

test("environment가 태그에만 있어도 읽는다", () => {
  assert.match(toSlack({ title: "m", tags: [["environment", "dev"]] }).text, /^\*\[dev\]\*/);
  assert.match(toSlack({ title: "m", environment: "dev" }, "dev 기본").text, /^\*\[dev · 기본\]\*/);
});

test("모르는 환경과 프로젝트 이름도 글자로만 보낸다", () => {
  const { text } = toSlack({ title: "m", environment: "<!a>", project: "<b>" });
  assert.match(text, /^\*\[&lt;!a&gt;\]\* &lt;b&gt; /);
});

test("토큰이 틀리면 404", async () => {
  assert.equal((await post("wrong", body, { "sentry-hook-signature": sign(body), "sentry-hook-resource": "event_alert" })).status, 404);
});

test("서명이 틀리거나 없으면 Slack을 부르지 않고 401", async () => {
  sent = undefined;
  assert.equal((await post("secret", body, { "sentry-hook-signature": sign(body, "other"), "sentry-hook-resource": "event_alert" })).status, 401);
  assert.equal((await post("secret", body, { "sentry-hook-resource": "event_alert" })).status, 401);
  assert.equal(sent, undefined);
});

test("event_alert가 아닌 리소스는 받기만 한다", async () => {
  sent = undefined;
  const b = JSON.stringify({ action: "created", data: {} });
  const res = await post("secret", b, { "sentry-hook-signature": sign(b), "sentry-hook-resource": "installation" });
  assert.equal(res.status, 200);
  assert.equal(sent, undefined);
});

test("event_alert는 봇으로 채널에 보내고 Slack 실패(ok:false 포함)는 502", async () => {
  globalThis.fetch = async (url, init) => ((sent = { url, init, body: JSON.parse(init.body) }), Response.json({ ok: false, error: "not_in_channel" }));
  const res = await post("secret", body, { "sentry-hook-signature": sign(body), "sentry-hook-resource": "event_alert" });
  assert.equal(res.status, 502);
  assert.equal(sent.url, "https://slack.com/api/chat.postMessage");
  assert.equal(sent.init.headers.authorization, "Bearer xoxb-t");
  assert.equal(sent.body.channel, "C_PROD");
  assert.match(sent.body.text, /\[운영 · 처음 남\]/);
  globalThis.fetch = async () => new Response("", { status: 500 });
  assert.equal((await post("secret", body, { "sentry-hook-signature": sign(body), "sentry-hook-resource": "event_alert" })).status, 502);
});

test("dev 알림은 dev 채널로, 운영과 환경을 모르는 알림은 운영 채널로 보낸다", async () => {
  globalThis.fetch = async (url, init) => ((sent = { url, init, body: JSON.parse(init.body) }), slackOk());
  const cases = [
    [{ ...event, environment: "dev" }, "C_DEV"],
    [{ ...event, environment: undefined, tags: [["environment", "dev"]] }, "C_DEV"],
    [event, "C_PROD"],
    [{ ...event, environment: "local" }, "C_PROD"],
    [{ ...event, environment: undefined }, "C_PROD"],
  ];
  for (const [e, channel] of cases) {
    assert.equal((await postAlert(alertBody(e, "기본"))).status, 200);
    assert.equal(sent.body.channel, channel, `environment=${e.environment ?? e.tags}`);
  }
});
