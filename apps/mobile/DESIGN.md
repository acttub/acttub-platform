---
version: 1
name: ACTTUB 앱
description: AI 연기 코칭 앱. 흰 바탕, 파랑 한 가지 강조색, Pretendard 단일 서체. 장식보다 대사·영상·코칭 내용이 먼저 보이는 조용한 연습실 화면.
colors:
  bg: "#FFFFFF"
  bg-soft: "#F2F4F6"
  bg-subtle: "#F9FAFB"
  border: "#E5E8EB"
  text: "#191F28"
  text-sub: "#4E5968"
  text-meta: "#6B7684"
  text-disabled: "#B0B8C1"
  icon-faint: "#8B95A1"
  blue: "#4880EE"
  blue-deep: "#3268D8"
  blue-soft: "#EAF3FE"
  blue-mask: "#BCD6F7"
  danger: "#E42939"
  danger-soft: "#FFF0F0"
  green: "#009959"
  green-soft: "#E5F8EF"
  amber: "#8A4B00"
  amber-soft: "#FFF8EC"
  flame: "#FF6B2C"
  flame-soft: "#FFF1E8"
  on-accent: "#FFFFFF"
  on-media-sub: "#FFFFFFB3"
  scrim: "#0F141E73"
  toast: "#191F28E6"
typography:
  fontFamily: Pretendard
  display: { fontSize: 28px, lineHeight: 36px, fontWeight: 700 }
  title1: { fontSize: 24px, lineHeight: 32px, fontWeight: 700 }
  title2: { fontSize: 20px, lineHeight: 28px, fontWeight: 700 }
  headline: { fontSize: 17px, lineHeight: 26px, fontWeight: 600 }
  body1: { fontSize: 16px, lineHeight: 24px, fontWeight: 400 }
  body1Bold: { fontSize: 16px, lineHeight: 24px, fontWeight: 700 }
  body2: { fontSize: 14px, lineHeight: 21px, fontWeight: 400 }
  body2Bold: { fontSize: 14px, lineHeight: 21px, fontWeight: 700 }
  caption: { fontSize: 13px, lineHeight: 19px, fontWeight: 400 }
  captionBold: { fontSize: 13px, lineHeight: 19px, fontWeight: 700 }
  micro: { fontSize: 12px, lineHeight: 16px, fontWeight: 600 }
rounded: { xs: 4px, sm: 8px, md: 12px, lg: 16px, xl: 24px, full: 999px }
spacing: { 1: 4px, 1.5: 6px, 2: 8px, 3: 12px, 4: 16px, 5: 20px, 6: 24px, 8: 32px, 10: 40px, gutter: 20px }
shadow-overlay: "0 6px 18px rgba(0,0,0,0.16)"
motion: { fast: 150ms, standard: 250ms, slow: 400ms }
easing: { enter: "cubic-bezier(0,0,0.2,1)", exit: "cubic-bezier(0.4,0,1,1)", standard: "cubic-bezier(0.4,0,0.2,1)" }
---

# ACTTUB 앱 디자인

[DESIGN.md 형식](https://github.com/VoltAgent/awesome-design-md)으로 앱 디자인 기준을 한 파일에 모은 문서입니다.
Pen MCP 없이 `acttub-design-system.pen`을 읽지 못하는 에이전트와, 앱 톤을 맞춰야 하는 저장소 밖 작업(발표 자료,
캐러셀)이 읽습니다.

- 값의 정본은 pen 파일이고, 코드는 `constants/palette.ts`·`tokens.ts`·`motion.ts`가 같은 값을 씁니다. 위 값이 그
  파일들과 어긋나면 `tests/design-system.test.mjs`가 실패합니다.
- 앱 전용입니다. 웹 화면은 다른 pen 파일을 따릅니다([조건부 정본](../../CLAUDE.md#조건부-정본)).
- 제품 정체성에서 나오는 규칙(평가표처럼 보이지 않기, AI 템플릿 장식 금지, 카피)은
  [PRD 「디자인」](../../docs/PRD.md#디자인)에 있고 여기에 옮겨 적지 않습니다.

## 색

- 강조색은 `blue` 하나입니다. 링크·선택된 글자처럼 작은 글자에는 `blue-deep`을 씁니다. `blue`는 흰 바탕 대비가
  3.75라 작은 글자에 쓰지 않습니다.
- 글자는 `text` > `text-sub` > `text-meta` > `text-disabled` 네 단계입니다. `icon-faint`는 아이콘에만 씁니다(글자
  대비 4.5 미만).
- 상태색은 짝으로 씁니다: `danger`/`danger-soft`, `green`/`green-soft`, `amber`/`amber-soft`, `blue`/`blue-soft`.
- `flame`은 연속일 불꽃 아이콘·채움에만 씁니다. 옆 글자는 `text`입니다.
- `blue-mask`는 리딩 화면에서 가린 대사 줄에만 씁니다.
- 영상 위 글자는 `on-accent`, 보조 글자는 `on-media-sub`입니다. 덮개 바닥은 `scrim`, 토스트는 `toast`입니다.

## 글자

Pretendard 하나만 씁니다. 위 11단계 밖의 크기·굵기를 새로 만들지 않고, 숫자 대신 단계 이름으로 씁니다.

## 배치

- 화면 좌우 여백은 `gutter`(20px)입니다.
- 간격은 `spacing` 표에서만 고릅니다. 6px(`1.5`)는 아이콘과 글자 사이에만 씁니다.

## 깊이

- 카드는 그림자 없이 1px `border` 테두리를 씁니다.
- `shadow-overlay`는 메뉴·토스트·시트·iOS 탭바처럼 떠 있는 요소에만 씁니다.

## 모서리

카드는 `lg`(16px), 입력·작은 칩은 `sm`~`md`, 알약 버튼·배지는 `full`입니다.

## 부품

- 새 화면·부품은 pen 파일 `4 부품`에 있는 것을 먼저 고릅니다.
- 같은 화면이 여러 곳에 나오면 모두 똑같이 만듭니다.

## 이렇게 합니다

- 첫 로딩은 빈 화면이나 스피너 대신 실제 배치와 같은 스켈레톤을 보여 줍니다.
- 처리 중인 버튼·영역에는 스피너 대신 짧은 상태 문구를 씁니다.
- 꼭 확인이 필요한 일만 화면 가운데 팝업으로 띄웁니다. 나머지는 화면 안에서 보여 주거나 전체 화면으로 넘깁니다.

## 하지 않습니다

- 하단 시트(bottom sheet)를 새로 만들지 않습니다.
- 마스코트·캐릭터 중심 장식이나 강조색 여러 개를 쓰지 않습니다.
- 색·크기·모서리·간격 숫자를 화면 코드에 직접 적지 않습니다.

## 움직임

나타날 때 `enter`, 사라질 때 `exit`, 자리 이동·펼치기는 `standard` 곡선을 씁니다. 기본 길이는 250ms, 짧은 반응은
150ms, 온보딩처럼 강조할 전환만 400ms입니다. 기기의 "동작 줄이기"를 따릅니다.
