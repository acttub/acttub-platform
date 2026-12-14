---
version: 1
name: ACTTUB 앱
description: AI 연기 코칭 앱. 흰 바탕, 파랑 한 가지 강조색, Pretendard 단일 서체. 장식보다 대사·영상·코칭 내용이 먼저 보이는 조용한 연습실 화면.
colors:
  primary: "{colors.blue}"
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
  display: { fontFamily: Pretendard, fontSize: 28px, lineHeight: 36px, fontWeight: 700 }
  title1: { fontFamily: Pretendard, fontSize: 24px, lineHeight: 32px, fontWeight: 700 }
  title2: { fontFamily: Pretendard, fontSize: 20px, lineHeight: 28px, fontWeight: 700 }
  headline: { fontFamily: Pretendard, fontSize: 17px, lineHeight: 26px, fontWeight: 600 }
  body1: { fontFamily: Pretendard, fontSize: 16px, lineHeight: 24px, fontWeight: 400 }
  body1Bold: { fontFamily: Pretendard, fontSize: 16px, lineHeight: 24px, fontWeight: 700 }
  body2: { fontFamily: Pretendard, fontSize: 14px, lineHeight: 21px, fontWeight: 400 }
  body2Bold: { fontFamily: Pretendard, fontSize: 14px, lineHeight: 21px, fontWeight: 700 }
  caption: { fontFamily: Pretendard, fontSize: 13px, lineHeight: 19px, fontWeight: 400 }
  captionBold: { fontFamily: Pretendard, fontSize: 13px, lineHeight: 19px, fontWeight: 700 }
  micro: { fontFamily: Pretendard, fontSize: 12px, lineHeight: 16px, fontWeight: 600 }
rounded: { xs: 4px, sm: 8px, md: 12px, lg: 16px, xl: 24px, full: 999px }
spacing: { 1: 4px, 1.5: 6px, 2: 8px, 3: 12px, 4: 16px, 5: 20px, 6: 24px, 8: 32px, 10: 40px, gutter: 20px }
shadow-overlay: { color: "#000000", opacity: 0.16, offsetX: 0px, offsetY: 6px, radius: 18px, elevation: 10 }
motion:
  fast: { duration: 150ms }
  standard: { duration: 250ms }
  slow: { duration: 400ms }
  ease-enter: { timingFunction: "cubic-bezier(0, 0, 0.2, 1)" }
  ease-exit: { timingFunction: "cubic-bezier(0.4, 0, 1, 1)" }
  ease-standard: { timingFunction: "cubic-bezier(0.4, 0, 0.2, 1)" }
components:
  button-large: { height: 48px, rounded: "{rounded.lg}", backgroundColor: "{colors.blue}", textColor: "{colors.on-accent}", typography: "{typography.headline}" }
  button-medium: { height: 40px, rounded: "{rounded.lg}", backgroundColor: "{colors.blue}", textColor: "{colors.on-accent}", typography: "{typography.body2Bold}" }
  button-small: { height: 32px, rounded: "{rounded.md}", backgroundColor: "{colors.blue-soft}", textColor: "{colors.blue-deep}", typography: "{typography.body2Bold}" }
  nav-header: { height: 44px, typography: "{typography.headline}" }
  select-card: { rounded: "{rounded.lg}", padding: 20px, backgroundColor: "{colors.bg}", textColor: "{colors.text}" }
  select-card-selected: { backgroundColor: "{colors.blue-soft}", textColor: "{colors.blue-deep}" }
---

# ACTTUB 앱 디자인

## Overview

[Google DESIGN.md 형식](https://github.com/google-labs-code/design.md)으로 앱 디자인 기준을 한 파일에 모은 문서입니다.
Pen MCP 없이 `acttub-design-system.pen`을 읽지 못하는 에이전트와, 앱 톤을 맞춰야 하는 저장소 밖 작업(발표 자료,
캐러셀)이 읽습니다.

- 앞부분 값은 앱 코드 `constants/palette.ts`·`tokens.ts`·`motion.ts`와 버튼·머리·고르기 카드 부품의 값과 같습니다.
  어긋나면 `tests/design-system.test.mjs`가 실패하고, 형식은 CI가 `@google/design.md lint`로 검사합니다.
- 앱 전용입니다. 웹 화면은 다른 pen 파일을 따릅니다([조건부 정본](../../CLAUDE.md#조건부-정본)).
- 제품 정체성에서 나오는 규칙(평가표처럼 보이지 않기, AI 템플릿 장식 금지, 카피)은
  [PRD 「디자인」](../../docs/PRD.md#디자인)에 있고 여기에 옮겨 적지 않습니다.

## Colors

- 강조색은 `blue` 하나입니다(`primary`). 링크·선택된 글자처럼 작은 글자에는 `blue-deep`을 씁니다. `blue`는 흰 바탕
  대비가 3.75라 작은 글자에 쓰지 않습니다.
- 글자는 `text` > `text-sub` > `text-meta` > `text-disabled` 네 단계입니다. `icon-faint`는 아이콘에만 씁니다(글자
  대비 4.5 미만).
- 상태색은 짝으로 씁니다: `danger`/`danger-soft`, `green`/`green-soft`, `amber`/`amber-soft`, `blue`/`blue-soft`.
- `flame`은 연속일 불꽃 아이콘과 연속 연습 축하 화면, 리딩에서 다르게 말한 어절 밑줄, 챌린지 지난주 결과 띠·NEW
  배지에만 씁니다. 연속일 숫자 같은 옆 글자는 `text`입니다.
- `blue-mask`는 리딩 화면에서 가린 대사 줄에만 씁니다.
- 영상 위 글자는 `on-accent`, 보조 글자는 `on-media-sub`입니다. 덮개 바닥은 `scrim`, 토스트는 `toast`입니다.

## Typography

Pretendard 하나만 씁니다. 위 11단계 밖의 크기·굵기를 새로 만들지 않고, 숫자 대신 단계 이름으로 씁니다.

## Layout

- 화면 좌우 여백은 `gutter`(20px)입니다.
- 간격은 `spacing` 표에서만 고릅니다. 6px(`1.5`)는 아이콘과 글자 사이에만 씁니다.

## Elevation & Depth

- 카드는 그림자 없이 1px `border` 테두리를 씁니다.
- `shadow-overlay`는 메뉴·토스트·iOS 탭바처럼 떠 있는 요소에만 씁니다. 값은 React Native 그림자 속성 그대로입니다
  (`radius`는 `shadowRadius`, `elevation`은 안드로이드). CSS로 옮길 때 흐림 값은 따로 맞춰 봅니다.

## Shapes

카드는 `lg`(16px), 입력·작은 칩은 `sm`~`md`, 알약 버튼·배지는 `full`입니다.

## Motion

나타날 때 `ease-enter`, 사라질 때 `ease-exit`, 자리 이동·펼치기는 `ease-standard` 곡선을 씁니다. 기본 길이는
`standard`(250ms), 짧은 반응은 `fast`(150ms), 온보딩처럼 강조할 전환만 `slow`(400ms)입니다. 기기의 "동작
줄이기"를 따릅니다.

## Components

- 새 화면·부품은 pen 파일 `4 부품`에 있는 것을 먼저 고르고, 코드는 `components/ui`의 같은 부품을 씁니다.
- 같은 화면이 여러 곳에 나오면 모두 똑같이 만듭니다.
- 버튼 높이는 큰 버튼 48, 중간 버튼 40, 작은 버튼 32 셋입니다(`components/ui/buttons.tsx`).
- 화면 머리 줄은 높이 44, 제목은 `headline`입니다(`components/ui/nav-header.tsx`).
- 고르는 카드는 안 고르면 1px `border` 테두리, 고르면 1.5px `blue` 테두리 + `blue-soft` 바탕 + `blue-deep` 글자입니다
  (`components/ui/select-card.tsx`).

## Do's and Don'ts

- 첫 로딩은 빈 화면이나 스피너 대신 실제 배치와 같은 스켈레톤을 보여 줍니다.
- 처리 중인 버튼·영역에는 스피너 대신 짧은 상태 문구를 씁니다. 목록을 당겨 새로고침할 때만 기기 기본 표시
  (`RefreshControl`)를 씁니다.
- 꼭 확인이 필요한 일만 화면 가운데 팝업으로 띄웁니다. 나머지는 화면 안에서 보여 주거나 전체 화면으로 넘깁니다.
- 하단 시트(bottom sheet)를 새로 만들지 않습니다. 짧은 선택은 붙는 메뉴, 긴 내용은 전체 화면 페이지로 엽니다.
- 마스코트·캐릭터 중심 장식이나 강조색 여러 개를 쓰지 않습니다.
- 색·크기·모서리·간격 숫자를 화면 코드에 직접 적지 않습니다.
