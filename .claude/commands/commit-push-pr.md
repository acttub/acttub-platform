---
description: 일반 작업 브랜치를 검증하고 커밋·push한 뒤 dev 대상 PR을 생성하거나 재사용한다
disable-model-invocation: true
---

# 커밋·push·PR

사용자가 이 명령을 직접 호출했을 때만 진행한다. force push와 머지는 하지 않는다.

1. `CLAUDE.md`, `docs/BRANCHING-STRATEGY.md`, `docs/agents/issue-tracker.md`,
   `.github/pull_request_template.md`를 확인한다. 저장소 루트에서 현재 브랜치를 검사한다.
   다음 가드를 bash로 실행하고 실패하면 커밋·push·PR 생성을 모두 중단한다.

   ```bash
   branch="$(git symbolic-ref --quiet --short HEAD)" || exit 1
   [[ "$branch" =~ ^(feat|fix)/SOMA-[0-9]+-.+$ ]] || exit 1
   ```

   허용 대상은 dev에서 시작한 `feat/SOMA-숫자-설명`, `fix/SOMA-숫자-설명`뿐이다.
   `main`, `dev`, `hotfix`, `release`와 그 하위 브랜치, detached HEAD 및 나머지 브랜치에서는 중단한다.
   `origin/dev`와 merge-base 및 브랜치 이력을 확인한다. 시작점을 확인할 수 없으면 중단하며 브랜치를 전환하지 않는다.
2. 이슈 키는 사용자·브랜치·기존 PR에서 확인하고 서로 다르면 중단한다. 키를 추측하거나 Jira 이슈를 만들지 않는다.
   `git remote -v`와 `git remote get-url --push --all origin`으로 대상 저장소를 확인한다.
   push URL이 여러 개거나 의도한 저장소인지 확인할 수 없으면 중단한다.
3. `git status --short`, staged·unstaged diff, untracked 목록과 `git diff origin/dev...HEAD`를 검토한다.
   현재 작업의 파일만 경로를 명시해 stage한다. `git add .`나 `git add -A`는 쓰지 않는다.
   기존 staged 변경에 다른 작업이 섞였거나 범위가 불명확하면 중단하고, 다른 변경을 reset·stash하지 않는다.
4. `verify.md`의 절차를 수행한다. 검사 실패나 대상 앱·필수 검사의 환경 부족·선행 실패가 있으면 중단한다.
   변경 범위 밖이라 미실행인 검사는 차단 사유가 아니다. 대상인 별도 CI 잡은 현재 CI 명령으로 검증하고,
   실행하지 못하면 미실행 사유를 보고한 뒤 중단한다. 검사 후 변경이 생기면 diff를 검토하고 영향받은 검사를 다시 수행한다.
5. 이 브랜치의 dev 대비 변경(커밋 전 변경 포함)에 `/code-review medium`을 돌린다. 지적을 고쳤으면 4번을 다시 수행한다.
   고치지 않을 지적은 PR 본문 Tradeoffs 에 까닭과 함께 적는다.
6. staged diff와 검증 대상을 대조하고 1번 가드 및 처음 확인한 브랜치와의 일치를 다시 확인한 뒤 커밋한다.
   커밋은 루트 규칙의 `<타입>(<스코프>): <한국어 평서형 요약>`을 따른다. 루트·공통 변경은 스코프를 생략하고,
   마침표와 이슈 키를 넣지 않는다. API 계약 파괴 시 `!`와 `BREAKING CHANGE:` footer 규칙을 따른다.
   커밋할 변경이 없으면 빈 커밋을 만들지 않고 기존 작업 커밋으로 진행한다.
   커밋한 뒤(커밋할 변경이 없으면 그대로) `.claude/hooks/require-code-review.sh mark`로 지금 HEAD 에 리뷰 표지를 남긴다.
   push·PR 생성 전에 PreToolUse 훅이 이 표지를 확인한다.
7. push 직전에 1번 가드, 최초 브랜치와 현재 브랜치의 일치, origin의 push URL을 다시 확인한다.
   검사 이후 HEAD·파일이 바뀌었다면 다시 검토·검증한다. upstream 설정에 맡기지 않고 같은 작업 브랜치만 push한다.

   ```bash
   git push --no-follow-tags --set-upstream origin "HEAD:refs/heads/$branch"
   ```

   `--force`, `--force-with-lease`, `+` refspec, `--all`, `--mirror`는 쓰지 않는다.
   `main`·`dev`에 직접 push하지 않는다. 거절되면 사유를 보고하고 중단하며 merge·rebase·강제 갱신으로 해결하지 않는다.
8. `gh pr list --state open --head "$branch" --json url,baseRefName,headRefName,title`로 기존 PR을 확인한다.
   같은 head의 PR이 있으면 base가 `dev`이고 제목의 이슈 키가 같은지 확인해 URL을 재사용한다.
   base·키가 다르거나 PR이 여러 개면 중단한다. 열린 PR이 없고 dev 대비 변경이 있을 때만 새 PR을 만든다.
   제목은 `SOMA-숫자 <한국어 요약>`으로, 본문은 PR 템플릿의 Why·What changed·Scope·Tradeoffs·Blast Radius·Verification 칸을 채우고 쓸 내용이 없는 칸은 지운다.
   Verification 에는 CI 결과가 아니라 실제로 돌려 본 것과 확인하지 못한 것, 그 이유를 적는다.
   본문을 임시 파일에 실제 줄바꿈으로 저장하고 검증한 변수로 다음 명령을 실행한다.

   ```bash
   gh pr create --base dev --head "$branch" --title "$pr_title" --body-file "$pr_body_file"
   ```

9. 커밋 SHA, push한 브랜치, 검증 결과·미실행 사유, PR URL과 base를 보고한다.
   PR 생성 실패 시 push 결과와 실패 사유를 구분한다. 자동 머지를 켜거나 PR을 머지하지 않는다.
