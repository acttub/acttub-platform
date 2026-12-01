// 홈서버를 끄는 동안만 운영(acttub.com/*)에 거는 점검 Worker. 켜고 끄기와 dev 시험은 maintenance.mjs가 한다.
// 서버가 꺼져 있어도 Cloudflare가 대신 답한다. API(/v2)는 503 maintenance JSON, 그 밖의 페이지는 한국어 점검 페이지다.
// /health만 서버로 넘긴다. 서버를 다시 켠 뒤 Worker를 떼기 전에 공개 경로(터널 → proxy → web → api)가 살아났는지 본다.

export const DEFAULT_MESSAGE = "더 안정적인 Acttub을 위해 서버를 손보고 있어요. 연습 기록은 그대로 남아 있어요.";
// 판정은 maintenance.mjs가 이 표시로 한다.
export const PAGE_MARKER = '<meta name="acttub-maintenance" content="on">';
const RETRY_AFTER_S = "60";

const escapeHtml = (s) =>
  s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

/** 켤 때 넘긴 안내 문구와 끝나는 예정 시각(ISO 8601). 시각을 읽을 수 없으면 null이다. */
export function maintenanceNotice(env) {
  const message = env.MAINTENANCE_MESSAGE?.trim() || DEFAULT_MESSAGE;
  const until = env.MAINTENANCE_UNTIL?.trim();
  return { message, until: until && !Number.isNaN(Date.parse(until)) ? until : null };
}

/** 「12월 2일 오전 3:00」. 서버와 사용자가 모두 한국에 있어 한국 시각으로 적는다. */
export function untilLabel(until) {
  return new Intl.DateTimeFormat("ko-KR", {
    timeZone: "Asia/Seoul",
    month: "long",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  }).format(new Date(until));
}

export function maintenancePage({ message, until }) {
  const untilLine = until ? `<p class="until">${untilLabel(until)}까지 예정이에요</p>` : "";
  return `<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="refresh" content="60">
${PAGE_MARKER}
<title>점검 중 · Acttub</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#fff;color:#191F28;
font-family:-apple-system,BlinkMacSystemFont,"Apple SD Gothic Neo","Malgun Gothic",sans-serif;text-align:center}
main{max-width:360px;padding:24px}
h1{font-size:22px;margin:0 0 12px}
p{font-size:16px;line-height:1.6;color:#4E5968;margin:0 0 8px;word-break:keep-all}
.until{color:#4880EE;font-weight:600}
.hint{font-size:13px;margin-top:20px}
</style>
</head>
<body>
<main>
<h1>지금은 점검 중이에요</h1>
<p>${escapeHtml(message)}</p>
${untilLine}
<p class="hint">이 페이지는 1분마다 다시 확인해요.</p>
</main>
</body>
</html>
`;
}

export default {
  async fetch(request, env) {
    const { pathname } = new URL(request.url);
    if (pathname === "/health") return fetch(request);
    const notice = maintenanceNotice(env);
    const headers = { "retry-after": RETRY_AFTER_S, "cache-control": "no-store" };
    // 오류 계약(CONTRACT §6-2)대로 detail은 코드다. 문구와 예정 시각은 형제 필드로 싣는다.
    if (pathname === "/v2" || pathname.startsWith("/v2/")) {
      return Response.json({ detail: "maintenance", ...notice }, { status: 503, headers });
    }
    const body = request.method === "HEAD" ? null : maintenancePage(notice);
    return new Response(body, { status: 503, headers: { ...headers, "content-type": "text/html; charset=utf-8" } });
  },
};
