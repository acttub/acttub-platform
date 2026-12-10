# PR 리뷰 기준

PR 이 열리면 Claude 가 이 기준으로 먼저 리뷰해 `claude[bot]` 이름으로 댓글을 답니다
([claude-review.yml](../../.github/workflows/claude-review.yml)). 승인하는 사람도 같은 기준으로 봅니다.
Claude 리뷰는 의견일 뿐이고 승인은 사람이 합니다(루트 `CLAUDE.md` 「커밋」).

## 짚는 것

이번 변경이 새로 만들거나 키운 문제만 짚습니다. 지적마다 어떤 입력·상태에서 무엇이 어떻게 틀리는지 적습니다.

- 틀린 동작, 데이터 손실, 보안 구멍, 배포·복구를 깨는 변경
- 정본과 어긋나는 변경
  - 기능의 행동(권한·오류 코드·한도·상태 전이) → [docs/specs/](../specs/README.md)
  - API·DB·마이그레이션 → [apps/api/CONTRACT.md](../../apps/api/CONTRACT.md)와 그 [계약 변경 절차](../../apps/api/CONTRACT.md#계약-변경-절차)
  - 마이그레이션이 직전 운영 API 를 깨지 않는지 → [BRANCHING-STRATEGY 「DB와 배포 안전성」](../BRANCHING-STRATEGY.md#db와-배포-안전성)
  - 배포 → [DEPLOY-HOME](../deploy/DEPLOY-HOME.md)
- 루트 `CLAUDE.md` 「규칙과 검사」 표의 규칙을 어기는 변경

## 짚지 않는 것

- 취향·이름·스타일, 변경 전부터 있던 문제
- CI 가 이미 잡는 것(빌드·타입·린트·테스트 실패)
