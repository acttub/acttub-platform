#!/usr/bin/env bash
# dev-merge-digest.sh 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/dev-merge-digest-test.sh
# PATH 앞에 가짜 gh·curl 을 둔다. 가짜 gh 는 받은 인자를 한 줄에 하나씩 남기고 GH_OUT 파일을 답으로 낸다.
# 가짜 curl 은 받은 본문(Slack 에 갈 payload)을 남기고, CURL_FAIL 이면 Slack 이 거절한 것처럼 답한다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/dev-merge-digest.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/dev-merge-digest-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
failures=0

mkdir -p "$WORK/bin"
cat > "$WORK/bin/gh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$@" > "$WORK/gh-args"
cat "$GH_OUT"
STUB
cat > "$WORK/bin/curl" <<'STUB'
#!/usr/bin/env bash
# 진짜 curl 처럼 HTTP 오류는 --fail 류 옵션이 있을 때만 종료 코드 22 로 낸다.
cat > "$WORK/payload"
if [ -n "${CURL_FAIL:-}" ]; then
  echo invalid_payload
  case " $* " in *" --fail "*|*" --fail-with-body "*) exit 22 ;; esac
  exit 0
fi
echo ok
STUB
chmod +x "$WORK/bin/gh" "$WORK/bin/curl"
export PATH="$WORK/bin:$PATH" WORK GITHUB_REPOSITORY=o/r DAY=2026-12-04 GH_TOKEN=t

# 경우마다 가짜 gh 의 답과 웹훅을 정해 스크립트를 돌린다. 종료 코드는 $WORK/status 에 남긴다.
run() {
  rm -f "$WORK/gh-args" "$WORK/payload"
  printf '%s' "$1" > "$WORK/gh-out"
  set +e
  GH_OUT="$WORK/gh-out" WEBHOOK="$2" "$SCRIPT" > "$WORK/out" 2>&1
  echo $? > "$WORK/status"
  set -e
}

fail() {
  echo "실패: $1"
  cat "$WORK/out"
  failures=$((failures + 1))
}

# 그날 머지가 없으면 보내지 않는다. 찾는 범위는 dev 로 머지된 PR, 한국 시각으로 그날 하루다.
run '[]' 'https://hooks.slack.test/x'
[ "$(cat "$WORK/status")" = 0 ] || fail "머지 없음: 종료 코드 $(cat "$WORK/status")"
[ ! -e "$WORK/payload" ] || fail "머지 없음: Slack 에 보냈다"
for want in --base dev --state merged 'merged:2026-12-04T00:00:00+09:00..2026-12-04T23:59:59+09:00'; do
  grep -qFx -- "$want" "$WORK/gh-args" || fail "머지 없음: gh 인자에 $want 가 없다"
done

# 머지가 있으면 머지 순서대로 번호·제목 링크·작성자를 한 메시지로 보낸다. 제목의 & < > 는 이스케이프한다.
prs='[
  {"number":12,"title":"B 고침 <b> & \"q\"","url":"https://github.com/o/r/pull/12","author":{"login":"bob"},"mergedAt":"2026-12-04T05:00:00Z"},
  {"number":11,"title":"A 더함","url":"https://github.com/o/r/pull/11","author":{"login":"alice"},"mergedAt":"2026-12-03T16:00:00Z"}
]'
run "$prs" 'https://hooks.slack.test/x'
want="$(printf '%s\n%s\n%s' \
  ':package: *2026-12-04 dev 머지* 2건' \
  '• <https://github.com/o/r/pull/11|#11 A 더함> · alice' \
  '• <https://github.com/o/r/pull/12|#12 B 고침 &lt;b&gt; &amp; "q"> · bob')"
[ "$(cat "$WORK/status")" = 0 ] || fail "머지 있음: 종료 코드 $(cat "$WORK/status")"
got="$(jq -r .text "$WORK/payload" 2>/dev/null || true)"
[ "$got" = "$want" ] || fail "머지 있음: 메시지가 다르다"$'\n'"기대: $want"$'\n'"실제: $got"
case "$got" in *@*) fail "머지 있음: 메시지에 @ 가 있다" ;; esac

# 웹훅이 없으면 보내지 않고 성공한다.
run "$prs" ''
[ "$(cat "$WORK/status")" = 0 ] || fail "웹훅 없음: 종료 코드 $(cat "$WORK/status")"
[ ! -e "$WORK/payload" ] || fail "웹훅 없음: Slack 에 보냈다"
# 글이 늦게 와도 끝까지 받아, 보내는 쪽이 끊긴 파이프로 실패하지 않는다.
(sleep 0.3; echo 글) | WEBHOOK='' "$(dirname "$SCRIPT")/slack-post.sh" > /dev/null || fail "웹훅 없음: 늦게 온 글에서 실패했다"

# Slack 이 거절하면 실행이 실패해 알림을 조용히 잃지 않는다.
CURL_FAIL=1 run "$prs" 'https://hooks.slack.test/x'
[ "$(cat "$WORK/status")" != 0 ] || fail "Slack 거절: 성공으로 끝났다"

if [ "$failures" -gt 0 ]; then
  echo "dev-merge-digest-test: $failures 건 실패"
  exit 1
fi
echo "dev-merge-digest-test: 모두 통과"
