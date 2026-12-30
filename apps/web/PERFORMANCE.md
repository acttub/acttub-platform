# 웹 성능 계약

## 목표

프로덕션 빌드의 랜딩 페이지(`/`)가 모바일 Lighthouse 성능 예산을 지키게 합니다. 예산 값·측정 횟수·중앙값 판정은
[lighthouserc.cjs](lighthouserc.cjs), 명령은 루트와 `apps/web`의 `package.json`의 `perf*` 스크립트가 정본입니다.

## 측정 범위

`/terms`는 API가 제공하는 동의 문서에 의존하므로 Lighthouse 수집 대상에 넣지 않습니다. 안정적인 API 픽스처가
마련된 뒤 별도 시나리오로 추가합니다.

## 실험실 점수와 Core Web Vitals

0~100 결과는 Lighthouse 실험실 점수입니다. 실제 Core Web Vitals는 배포 후 실제
사용자 기반 Chrome UX Report 또는 Search Console 데이터로 확인합니다. 이 필드
데이터의 누적 기간은 일상적인 개발 피드백 루프로 사용할 수 없습니다. TBT는 실험실 진단 지표이며 INP를 대체하지 않습니다.

Lighthouse 또는 Chrome 버전이 바뀌면 점수도 달라질 수 있으므로 의도적으로 업그레이드하고 새 기준선을 기록합니다.
