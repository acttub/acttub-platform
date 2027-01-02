<!-- 제목은 `SOMA-123 <한국어 요약>` 형식으로 적어주세요(docs/BRANCHING-STRATEGY.md 「PR과 Jira」). 키가 있어야 Jira 이슈에 연결됩니다. -->
<!-- 릴리스 PR(`dev`·`release/*` → `main`)은 이 템플릿이 아닙니다. 주소에 `?template=release.md`를 붙여 열면
     릴리스 전용 템플릿이 붙습니다. `dev`에서 열 때는 아래 링크를 씁니다.
     https://github.com/acttub/acttub-platform/compare/main...dev?template=release.md -->
<!-- 승인하는 사람이 1분 안에 읽는 브리핑입니다. 40줄 이하로 쓰고, 쓸 내용이 없는 칸은 제목째 지웁니다.
     칸과 순서는 pstack 의 PR 여는 절차(poteto-mode playbooks/opening-a-pr.md)와 같습니다. 칸 이름은 영어 그대로,
     내용은 한국어로 씁니다. pstack 이 칸을 바꾸면 이 파일도 맞춥니다. -->

## Why

<!-- 무엇이 문제였나, 누가 무엇을 못 했나. -->

## What changed

<!-- 동작 단위로. 파일 나열이 아니라. -->

## Scope

<!-- 이번 PR 에서 하지 않은 것과 후속 작업(Jira 키). -->

## Tradeoffs

<!-- 검토자가 「왜 이렇게 안 했어?」라고 물을 만한, 버린 방법과 이유만. -->

## Blast Radius

<!-- diff 밖에서 영향받는 곳(이 API·필드·컬럼·스위치·예약 작업을 읽는 곳, 아직 업데이트하지 않은 옛 앱 버전)과
     그런데도 안전한 이유 한 가지. 기준: REVIEW.md -->

## Verification

<!-- PR 에서는 CI 가 돌지 않습니다. /verify 로 돌린 검사와 결과, 실제로 해 본 것(dev 배포 뒤 동작, 실기기, 스크린샷),
     확인하지 못한 것과 그 이유를 적습니다. 스모크 대상이면 전체 검사 실행 링크도 적습니다. -->

- [ ] API 계약을 바꿨다면: apps/api/CONTRACT.md 「계약 변경 절차」의 완료 기준
