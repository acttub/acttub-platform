#!/usr/bin/env bash
# jira-status.sh 의 판정 테스트. 어느 디렉토리에서 실행해도 된다.
#   .github/scripts/jira-status-test.sh
# PATH 앞에 가짜 curl 을 두어 Jira 를 흉내 낸다. 이슈 상태는 STATUS_<번호> 로 정하고, 가짜 curl 은 받은 요청을
# 로그에 남긴다. 경우마다 스크립트가 보낸 전환(POST)만 뽑아 기대와 맞춘다.
set -euo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/jira-status.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/jira-status-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
failures=0

mkdir -p "$WORK/bin"
cat > "$WORK/bin/curl" <<'STUB'
#!/usr/bin/env bash
# 가짜 curl. 마지막 인자가 주소, -X 가 메서드, -d 가 본문이다.
method=GET; data=""; url=""
while [ $# -gt 0 ]; do
  case "$1" in
    -X) method="$2"; shift 2 ;;
    -d) data="$2"; shift 2 ;;
    -u|-H|-w) shift 2 ;;
    -*) shift ;;
    *) url="$1"; shift ;;
  esac
done
key="$(printf '%s' "$url" | grep -oE 'SOMA-[0-9]+' | head -1)"
num="${key#SOMA-}"
echo "$method $key $data" >> "$CURL_LOG"
var="STATUS_$num"; status="${!var:-없음}"
case "$status" in
  "해야 할 일") cat=new ;;
  "완료") cat=done ;;
  *) cat=indeterminate ;;
esac
if [ "$method" = POST ]; then printf '\n204'; exit 0; fi
case "$url" in
  */transitions)
    printf '%s\n200' '{"transitions":[{"id":"2","to":{"name":"진행 중"}},{"id":"3","to":{"name":"검토 중"}},{"id":"5","to":{"name":"완료"}},{"id":"6","to":{"name":"해야 할 일"}}]}' ;;
  *)
    if [ "$status" = 없음 ]; then printf '{}\n404'; exit 0; fi
    printf '{"fields":{"status":{"name":"%s","statusCategory":{"key":"%s"}}}}\n200' "$status" "$cat" ;;
esac
STUB
chmod +x "$WORK/bin/curl"

# run <기대 POST 목록> <env...> — 스크립트를 돌리고 "키:전환id" 를 공백으로 이어 맞춘다. 실패하면 "스크립트실패".
run() {
  local want="$1"; shift
  local log="$WORK/curl.log" got
  : > "$log"
  if env -i PATH="$WORK/bin:$PATH" CURL_LOG="$log" JIRA_EMAIL=bot@example.com JIRA_API_TOKEN=t \
      "$@" bash "$SCRIPT" > "$WORK/out.txt" 2>&1; then
    got="$(awk '$1 == "POST" { match($0, /"id":"[0-9]+"/); print $2 ":" substr($0, RSTART + 6, RLENGTH - 7) }' "$log" | sort | tr '\n' ' ' | sed 's/ $//')"
  else
    got="스크립트실패"
  fi
  if [ "$got" = "$want" ]; then
    echo "ok   $*"
  else
    echo "FAIL $*"; echo "     기대: [$want]"; echo "     실제: [$got]"; sed 's/^/     | /' "$WORK/out.txt"
    failures=$((failures + 1))
  fi
}

# 브랜치 생성: 해야 할 일만 진행 중으로
run "SOMA-1:2" EVENT=create REF=feat/SOMA-1-login STATUS_1="해야 할 일"
run "" EVENT=create REF=feat/SOMA-1-login STATUS_1="검토 중"
run "" EVENT=create REF=feat/SOMA-1-login STATUS_1="보류 중"
run "" EVENT=create REF=chore/no-key
# PR 열기: 완료도 검토 중도 아니면 검토 중으로
run "SOMA-2:3" EVENT=pull_request ACTION=opened DRAFT=false TITLE="SOMA-2 로그인을 고친다" STATUS_2="진행 중"
run "SOMA-2:3" EVENT=pull_request ACTION=ready_for_review DRAFT=false TITLE="SOMA-2 로그인을 고친다" STATUS_2="해야 할 일"
run "" EVENT=pull_request ACTION=opened DRAFT=true TITLE="SOMA-2 로그인을 고친다" STATUS_2="진행 중"
run "" EVENT=pull_request ACTION=opened DRAFT=false TITLE="SOMA-2 로그인을 고친다" STATUS_2="완료"
run "" EVENT=pull_request ACTION=opened DRAFT=false TITLE="SOMA-2 로그인을 고친다" STATUS_2="검토 중"
# 제목에 키가 없으면(역병합, 릴리스) 브랜치에 키가 있어도 건드리지 않는다
run "" EVENT=pull_request ACTION=opened DRAFT=false REF=chore/SOMA-3-backmerge TITLE="chore: 운영 릴리스를 dev에 역병합한다" STATUS_3="진행 중"
# PR 머지: 완료가 아니면 완료로
run "SOMA-4:5" EVENT=pull_request ACTION=closed MERGED=true TITLE="SOMA-4 결제를 고친다" STATUS_4="검토 중"
run "" EVENT=pull_request ACTION=closed MERGED=false TITLE="SOMA-4 결제를 고친다" STATUS_4="검토 중"
run "" EVENT=pull_request ACTION=closed MERGED=true TITLE="SOMA-4 결제를 고친다" STATUS_4="완료"
# 키 여러 개, 같은 키 반복
run "SOMA-5:5 SOMA-6:5" EVENT=pull_request ACTION=closed MERGED=true TITLE="SOMA-5 SOMA-6 SOMA-5 둘을 고친다" STATUS_5="진행 중" STATUS_6="검토 중"
# 없는 이슈는 경고만 하고 다른 키는 옮긴다
run "SOMA-8:5" EVENT=pull_request ACTION=closed MERGED=true TITLE="SOMA-7 SOMA-8 고친다" STATUS_8="검토 중"
# Secrets 가 없으면 아무것도 부르지 않고 성공으로 끝난다
run "" EVENT=pull_request ACTION=opened DRAFT=false TITLE="SOMA-2 로그인을 고친다" STATUS_2="진행 중" JIRA_API_TOKEN=

if [ "$failures" -gt 0 ]; then
  echo "$failures 건 실패"
  exit 1
fi
echo "모두 통과"
