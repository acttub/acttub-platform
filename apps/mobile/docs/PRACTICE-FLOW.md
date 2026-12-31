# 앱 연습 흐름

연습 화면을 앱에 옮긴 대응과, 옮기면서 정한 규칙을 적어 둔다. 화면을 고칠 때 어디를 건드리는지 알 수 있게 하는 것이
목적이다. 화면 번호는 pen의 것이다.
Practice Stage 이름은 [연습 스펙 「연습 화면의 전환」](../../../docs/specs/practice/README.md#연습-화면의-전환),
화면이 지키는 규칙은 [연습 스펙](../../../docs/specs/practice/README.md)에 있다.

## 화면 대응표

| pen | 앱 파일 | 하는 일(Practice Stage) |
|---|---|---|
| A8 · A9.1 | `app/upload.tsx` | 준비. 세션 목적(누르면 바로 다음) → 영상 고르기(맨 아래 권리 체크·시작)가 **한 화면의 두 상태**다. 장면 적기 단계는 없다(SOMA-778) |
| A10 | `app/coach.tsx` · `components/coach-waiting.tsx` | 분석 대기. 코치 화면 안의 「영상 보는 중」 말풍선이고, 끝나면 같은 화면에서 대화를 연다. `app/analyzing.tsx`는 옛 주소를 코치로 넘기기만 한다 |
| A11 · A11.1 | `app/coach.tsx` | 대화. 위에 「AI가 본 장면」 한 줄, 코치 말과 내 답(파란 말풍선)이 카톡처럼 쌓이고, 아래에 지금 질문의 예시 답 1~2개·잘 모르겠어요(세로 칩)와 입력 줄 |
| ⑧ | `app/journal.tsx` | 배우 일지(SOMA-720). 새로 만들지 않고, 연습 기록에서 일지가 있는 회차를 열면 전에 만든 일지를 보고 고친다. 코칭이 끝나면 `app/coaching-done.tsx`(오늘 코칭 끝·코칭 평가)로 간다 |
| A12 | `app/report-detail.tsx` | 지난 연습 노트(연습 기록에서 연다. 배우 일지가 있으면 일지 화면으로 넘긴다). 묶음에 열린 테이크가 있으면 「대화 이어 가기」, 없으면 「다음 테이크 찍기」 |
| A1.1 · A1.2 | `app/history.tsx` · `app/practice-group.tsx` | 연습 기록과 묶음 상세. 열린 테이크가 있으면 「대화 중」 줄·「대화 이어 가기」가 코치 화면(분석 중이면 기다렸다 대화)으로, 없으면 「다음 테이크 찍기」가 준비 화면으로 간다 |

업로드는 연습 화면에 없다. 준비 화면은 새로 찍거나 갤러리·「전에 찍은 영상」(`app/past-videos.tsx`)에서 고르기만 하고, 올리기는 보관함의 올리기 큐
(`lib/library/library-runner.ts`)가 한다(practice.record).

만들지 않은 것:

- **분석 확인 대화·확정(옛 목업 M7.1-R·M7.2-R)** — 기존 갈래 전용 화면이다(practice.coach). 앱은 분석이 끝나면 대화로 곧장 간다.
- **세션 목록 드로어(옛 목업 M8-R)** — 앱은 탭 구조라서 드로어를 넣으면 이동 경로가 둘이 된다. 지난 연습은 연습 기록(A1.1)에서 본다.

## '영상·장면 보기'

분석 대기와 대화는 펼친 영상 `SceneFoldBody`를 `components/practice-chrome.tsx` 한곳에서 가져다 쓴다 — 화면마다 다시
만들면 간격과 색이 조금씩 어긋난다.

## 개발용 UI 미리보기

영상 업로드와 Gemini 분석을 지나지 않고 연습 화면을 여는 통로. **개발 빌드에서만**
열린다 (`__DEV__`).

- 들어가는 곳: 설정 → `UI 미리보기 (개발용)`
- 딥링크: `actingapp://ui-preview`, `actingapp://ui-preview?go=<analyzing|coach>`

**`__DEV__` 확인은 `lib/preview-video.ts` 한 곳에서만 한다.** 화면마다 가드를 두면
한 군데를 빼먹었을 때 배포 빌드에 가짜 영상이 뜬다.

## 서버와 맞춰야 하는 것

막힘 값(큰 갈래·세부)은 서버가 받는 값과 **글자까지 같아야 한다.** 값 목록은
[practice.start](../../../docs/specs/practice/start.md#규칙제약)에 있고, 앱은 `app/upload.tsx`·`lib/practice/types.ts`가
들고 있다. 서버가 이 값으로 코치를 가른다(분석/표현).

## 검증

화면 확인은 시뮬레이터에서 위 딥링크로 한다.

```
xcrun simctl openurl booted "actingapp://ui-preview?go=coach"
xcrun simctl io booted screenshot out.png
```

누르고 입력하는 동작은 [drive-app 스킬](../../../.claude/skills/drive-app/SKILL.md)이 AXe로 넣는다.
