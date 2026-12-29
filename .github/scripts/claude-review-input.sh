#!/usr/bin/env bash
# Claude 리뷰가 읽을 PR 정보·diff·지난 댓글을 작업 폴더 안 .claude-review/ 에 받아 둔다. claude-review.yml 이 부른다.
# 저장소가 공개라 PR 에는 누구나 글을 쓸 수 있다. 팀원과 리뷰 자신이 쓴 글만 담는다. 테스트는 claude-review-input-test.sh.
#   env: GH_TOKEN, GITHUB_REPOSITORY, PR(번호), HEAD_SHA(리뷰할 커밋)
set -euo pipefail

api="repos/$GITHUB_REPOSITORY"
rm -rf .claude-review
mkdir .claude-review
cd .claude-review

# claude[bot] 은 줄에 단 지적(과 옛 요약), github-actions[bot] 은 claude-review.yml 이 표시를 붙여 다는 요약이다.
# 사람은 이름에 대괄호를 쓸 수 없어 두 이름을 흉내 내지 못한다.
trusted='
  def team: .author_association | IN("OWNER", "MEMBER", "COLLABORATOR");
  def review: .user.login == "claude[bot]"
    or (.user.login == "github-actions[bot]" and (.body // "" | startswith("<!-- claude-review -->")));'

# 봇이 연 PR(의존성 올리기)의 본문은 바깥 저장소의 글을 옮긴 것이라 뺀다.
gh api "$api/pulls/$PR" | jq --arg head "$HEAD_SHA" "$trusted"'
  {number, title, author: .user.login, base: .base.ref, head: $head, changed_files,
   body: (if team then .body else "(팀원이 쓴 본문이 아니라 담지 않았다)" end)}' > pr.json
gh api --paginate "$api/pulls/$PR/files" | jq -rs 'add // [] | .[] | "\(.status)\t\(.filename)"' > files.txt
gh api -H 'Accept: application/vnd.github.diff' "$api/compare/$(jq -r .base pr.json)...$HEAD_SHA" > pr.diff \
  || echo "diff 가 커서 받지 못했다. files.txt 에 적힌 파일을 직접 읽는다." > pr.diff
gh api --paginate "$api/issues/$PR/comments" | jq -s "$trusted"'
  add // [] | map(select(team or review) | {author: .user.login, author_association, created_at, body})' > comments.json
gh api --paginate "$api/pulls/$PR/comments" | jq -s "$trusted"'
  add // [] | map(select(team or review)
    | {id, in_reply_to_id, author: .user.login, author_association, path, line, original_line, created_at, body})' > inline-comments.json
