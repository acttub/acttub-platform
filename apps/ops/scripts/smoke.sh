#!/usr/bin/env bash
# ops 의 Node 빌드를 합성 값으로 띄워 리다이렉트·보안 헤더·로그인·주요 화면을 본다. `pnpm --filter ops build` 뒤에 부른다.
# 서버 출력에 「Server listening」 줄과 `smoke-outbound-blocked` 줄 말고 한 줄이라도 있으면 실패다(화면이 던진 오류는
# `[ERROR]` 줄과 스택 줄로 찍힌다). 호스트는 빌드 때와 같은 OPS_HOST·OPS_ADS_HOSTS 를 읽는다(없으면 운영 주소).
set -euo pipefail

ops="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
entry="$ops/dist/server/entry.mjs"
[ -f "$entry" ] || { echo "$entry 가 없다. 먼저 pnpm --filter ops build" >&2; exit 2; }

host_list="$(node --input-type=module -e \
  "const { parseOpsHosts } = await import(process.argv[1]); const h = parseOpsHosts(process.env); console.log([h.site, ...h.ads].join(' '))" \
  "$ops/src/lib/ops-hosts.ts")"
read -r -a hosts <<< "$host_list"
site_host="${hosts[0]}"
ads_host="${hosts[1]}"

tmp="$(mktemp -d "${TMPDIR:-/tmp}/ops-smoke.XXXXXX")"
pid=""
cleanup() {
  if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  rm -rf "$tmp"
}
trap cleanup EXIT

# Node fetch(undici)와 google-play-scraper(got) 모두 dns.lookup 을 지나므로 바깥 호출을 여기서 막는다.
cat > "$tmp/offline.mjs" <<'EOF'
import dns from 'node:dns'
const local = new Set(['localhost', '127.0.0.1', '::1'])
const refuse = (hostname) => {
  process.stderr.write(`smoke-outbound-blocked ${hostname}\n`)
  return Object.assign(new Error(`smoke: ${hostname} 조회를 막음`), { code: 'ENOTFOUND', hostname })
}
const lookup = dns.lookup
dns.lookup = function (hostname, options, callback) {
  if (local.has(hostname)) return lookup.call(this, hostname, options, callback)
  process.nextTick(typeof options === 'function' ? options : callback, refuse(hostname))
}
const promisesLookup = dns.promises.lookup
dns.promises.lookup = async (hostname, options) => {
  if (local.has(hostname)) return promisesLookup(hostname, options)
  throw refuse(hostname)
}
EOF

port="$(node -e "const s=require('net').createServer().listen(0,'127.0.0.1',()=>{console.log(s.address().port);s.close()})")"
base="http://127.0.0.1:$port"
admin_password=smoke-admin-password
env -i PATH="$PATH" HOME="$HOME" HOST=127.0.0.1 PORT="$port" \
  ADMIN_PASSWORD="$admin_password" ADMIN_SECRET=smoke-admin-secret ADS_ADMIN_PASSWORD=smoke-ads-password \
  OPS_TEAM_ACTORS='{"actors":[{"actor":"aaaaaaaa","who":"합성 팀 계정"}]}' \
  OPS_ADVISORS='{"advisors":[{"name":"합성 자문","hashes":["aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"]}]}' \
  node --import "$tmp/offline.mjs" "$entry" > "$tmp/server.log" 2>&1 &
pid=$!

for _ in $(seq 50); do
  curl -s -o /dev/null --max-time 2 "$base/ops" && break
  kill -0 "$pid" 2>/dev/null || { echo "서버가 뜨지 못했다" >&2; cat "$tmp/server.log" >&2; exit 1; }
  sleep 0.2
done

failures=0
pass() { printf 'ok    %s\n' "$1"; }
fail() { printf 'FAIL  %s\n' "$1"; failures=$((failures + 1)); }
request() { curl -s --max-time 30 -o "$tmp/body" -D "$tmp/h" -w '%{http_code}' "$@" || true; }
header() { { grep -i "^$1:" "$tmp/h" || true; } | head -1 | cut -d' ' -f2- | tr -d '\r'; }

redirect() {
  local name="$1" want="$2" code location
  shift 2
  code="$(request "$@")"
  location="$(header location)"
  if [ "$code" = 307 ] && [ "$location" = "$want" ]; then pass "$name → 307 $location"
  else fail "$name: 기대 307 $want, 실제 $code ${location:-Location 없음}"; fi
}
tls_proxy=(-H 'X-Forwarded-Proto: https')
redirect '/?x=1' '/ops?x=1' "$base/?x=1"
for alias in "${hosts[@]:2}"; do
  redirect "$alias/ops/app-ads?x=1" "https://$ads_host/ops/app-ads?x=1" -H "Host: $alias" "${tls_proxy[@]}" "$base/ops/app-ads?x=1"
done
redirect "$ads_host/" /ops/app-ads -H "Host: $ads_host" "${tls_proxy[@]}" "$base/"

code="$(request "$base/ops")"
[ "$code" = 200 ] && pass "/ops 로그인 전 200" || fail "/ops 로그인 전: 기대 200, 실제 $code"
for pair in 'X-Content-Type-Options: nosniff' 'Referrer-Policy: strict-origin-when-cross-origin' \
  'X-Frame-Options: SAMEORIGIN' 'X-Robots-Tag: noindex, nofollow'; do
  got="$(header "${pair%%: *}")"
  [ "$got" = "${pair#*: }" ] && pass "/ops $pair" || fail "/ops ${pair%%: *}: 기대 「${pair#*: }」, 실제 「${got}」"
done

rules="$(header Speculation-Rules | tr -d '"')"
code="$(request "$base$rules") $(header Content-Type)"
[ "$code" = '200 application/speculationrules+json' ] && pass "미리 그릴 링크 규칙 $rules" || fail "미리 그릴 링크 규칙 ${rules:-주소 없음}: 실제 $code"

login() { request "$@" --data-urlencode action=login --data-urlencode "password=$admin_password" "$base/ops"; }
code="$(login -H 'Host: evil.example' -H 'Origin: http://evil.example')"
[ "$code" = 403 ] && pass "목록 밖 Host 로그인 POST → 403" || fail "목록 밖 Host 로그인 POST: 기대 403, 실제 $code"

ops_site=(-H "Host: $site_host" "${tls_proxy[@]}")
code="$(login "${ops_site[@]}" -H "Origin: https://$site_host")"
cookie="$(header set-cookie)"
if [ "$code" = 302 ] && [[ "$cookie" == acttub_ops=* && "$cookie" == *Secure* ]]; then pass "로그인 POST → 302, Secure 세션 쿠키"
else fail "로그인 POST: 기대 302 와 Secure acttub_ops 쿠키, 실제 $code ${cookie:-Set-Cookie 없음}"; fi

for pair in /ops/users=/ops/use /ops/ads='/ops/acquisition?tab=ads' /ops/features=/ops/feedback /ops/ai='/ops/system?tab=ai'; do
  code="$(request "${ops_site[@]}" -H "Cookie: ${cookie%%;*}" "$base${pair%%=*}")"
  [ "$code $(header location)" = "307 ${pair#*=}" ] && pass "옛 주소 ${pair%%=*} → ${pair#*=}" || fail "옛 주소 ${pair%%=*}: 기대 307 ${pair#*=}, 실제 $code $(header location)"
done

for page in /ops /ops/reports /ops/actors /ops/sessions /ops/use /ops/acquisition /ops/feedback /ops/system /ops/app-ads /ops/blog/new; do
  code="$(request "${ops_site[@]}" -H "Cookie: ${cookie%%;*}" "$base$page")"
  if [ "$code" != 200 ]; then fail "$page 로그인 뒤: 기대 200, 실제 $code"
  elif grep -q 'name="password"' "$tmp/body"; then fail "$page 로그인 뒤: 200 이지만 로그인 폼이다"
  elif grep -oE '<script[^>]*>' "$tmp/body" | grep -vE ' src=|application/json' >"$tmp/inline"; then
    fail "$page: 화면에 적힌 스크립트는 보안 헤더(CSP)가 막는다. 파일로 옮긴다: $(sort -u "$tmp/inline" | xargs)"
  else pass "$page 로그인 뒤 200, 스크립트는 모두 파일"; fi
done

# 한 방문자가 여러 번 틀리면 맞는 비밀번호도 받지 않고, 다른 방문자는 그대로 들어온다.
visitor() { login "${ops_site[@]}" -H "Origin: https://$site_host" -H "CF-Connecting-IP: $1"; }
wrong=()
for _ in $(seq 10); do
  curl -s -o /dev/null --max-time 30 "${ops_site[@]}" -H "Origin: https://$site_host" -H 'CF-Connecting-IP: 192.0.2.1' \
    -d action=login -d password=wrong "$base/ops" & wrong+=($!)
done
wait "${wrong[@]}"
code="$(visitor 192.0.2.1) $(visitor 192.0.2.2)"
[ "$code" = '429 302' ] && pass "열 번 틀린 방문자만 429" || fail "로그인 시도 제한: 기대 「429 302」, 실제 「$code」"

# 로그인 전에 읽는 양식은 몇 KB 까지만 받는다. 길이를 밝히지 않은 본문도 읽으면서 끊는다.
head -c 200000 /dev/zero | tr '\0' a >"$tmp/large"
for length in 'Content-Length: 200000' 'Transfer-Encoding: chunked'; do
  code="$(request "${ops_site[@]}" -H "Origin: https://$site_host" -H "$length" -H 'Expect:' --data-binary "@$tmp/large" "$base/ops")"
  [ "$code" = 413 ] && pass "너무 큰 양식 → 413 ($length)" || fail "너무 큰 양식 ($length): 기대 413, 실제 $code"
done

kill "$pid" 2>/dev/null || true
wait "$pid" 2>/dev/null || true
pid=""
errors="$(grep -vE '\[@astrojs/node\] Server listening on |^smoke-outbound-blocked ' "$tmp/server.log" | grep . || true)"
if [ -z "$errors" ]; then pass "서버 로그에 오류 없음"
else fail "서버 로그에 오류 $(printf '%s\n' "$errors" | wc -l | tr -d ' ')줄:"; printf '%s\n' "$errors" | head -40 | sed 's/^/      /'; fi
blocked="$(sed -n 's/^smoke-outbound-blocked //p' "$tmp/server.log" | sort -u | xargs)"
echo "막은 바깥 호출: ${blocked:-없음}"

if [ "$failures" -ne 0 ]; then
  printf '\n✗ ops 연기 시험 %s건 실패\n' "$failures" >&2
  exit 1
fi
printf '\n✔ ops 연기 시험 통과\n'
