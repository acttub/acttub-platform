# 앱 연습 흐름

연습 화면을 앱에 옮긴 대응과, 옮기면서 정한 규칙을 적어 둔다. 화면을 고칠 때 어디를 건드리는지 알 수 있게 하는 것이
목적이다. 화면 번호는 pen의 것이다. 옛 목업의 M 번호는 각 기능 스펙의 `화면`
줄에 대응 화면으로 남아 있다. Practice Stage 이름은 [ARCHITECTURE 「연습 화면의 전환」](../../../docs/ARCHITECTURE.md#연습-화면의-전환),
화면이 지키는 규칙은 [연습 스펙](../../../docs/specs/practice/README.md)에 있다.

## 화면 대응표

| pen | 앱 파일 | 하는 일(Practice Stage) |
|---|---|---|
| A8 · A9.1 | `app/upload.tsx` | 준비. 세션 목적(누르면 바로 다음) → 영상 고르기(맨 아래 권리 체크·시작)가 **한 화면의 두 상태**다. 장면 적기 단계는 없다(SOMA-778) |
| A10 | `app/coach.tsx` · `components/coach-waiting.tsx` | 분석 대기. 코치 화면 안의 「영상 보는 중」 말풍선이고, 끝나면 같은 화면에서 대화를 연다. `app/analyzing.tsx`는 옛 주소를 코치로 넘기기만 한다 |
| A11 · A11.1 | `app/coach.tsx` | 대화. 위에 「AI가 본 장면」 한 줄, 코치 말과 내 답(파란 말풍선)이 카톡처럼 쌓이고, 아래에 지금 질문의 예시 답 1~2개·잘 모르겠어요(세로 칩)와 입력 줄 |
| ⑧ | `app/journal.tsx` | 배우 일지(SOMA-720). 코칭이 끝나면 고정 질문 4개 → 요약형 완성 일지 → 「편집」. 「저장하기」 뒤 `app/coaching-done.tsx`(오늘 코칭 끝·코칭 평가). 연습 기록에서 일지가 있는 회차를 열어도 여기다 |
| A12 | `app/report-detail.tsx` | 지난 연습 노트(연습 기록에서 연다. 배우 일지가 있으면 일지 화면으로 넘긴다). 묶음에 열린 테이크가 있으면 「대화 이어 가기」, 없으면 「다음 테이크 찍기」 |
| A1.1 · A1.2 | `app/(tabs)/history.tsx` · `app/practice-group.tsx` | 연습 기록과 묶음 상세. 열린 테이크가 있으면 「대화 중」 줄·「대화 이어 가기」가 코치 화면(분석 중이면 기다렸다 대화)으로, 없으면 「다음 테이크 찍기」가 준비 화면으로 간다 |
| 시안 ②③ | `app/acti-chat.tsx` | 액티한테 질문하기([reading.acti-chat](../../../docs/specs/reading/acti-chat.md), SOMA-1423). 탭 밖 스택 화면이고 회차가 없다. 연습 탭 넷째 칸 「액티한테 질문하기」와 대본 상세 「액티에게 묻기」(그 대본을 붙인 채)가 연다. ＋는 키보드 자리 패널(내 대본 · 새 대본 가져오기 · 영상 코칭)이고, 답 속 파란 인용을 누르면 앞뒤 두 줄 카드와 「대본에서 보기」(`app/reading/full.tsx`의 그 줄)가 열린다 |

영상 없이 말로 코칭 받기(`app/talk.tsx`)는 입구만 뺐다(SOMA-1423). 준비 화면의 목적 고르기와 「다른 연습」에 그 칸이 없고,
라우트는 옛 링크를 위해 남겨 둔다.

업로드는 연습 화면에 없다. 준비 화면은 보관함의 영상을 고르기만 하고, 올리기는 보관함의 올리기 큐
(`lib/library/library-runner.ts`)가 한다(practice.record).

만들지 않은 것:

- **분석 확인 대화·확정(옛 목업 M7.1-R·M7.2-R)** — 기존 갈래 전용 화면이다(practice.coach). 앱은 분석이 끝나면 대화로 곧장 간다.
- **세션 목록 드로어(옛 목업 M8-R)** — 앱은 탭 구조라서 드로어를 넣으면 이동 경로가 둘이 된다. 지난 연습은 연습 기록(A1.1)에서 본다.

## '영상·장면 보기'

분석 대기와 대화는 펼친 영상 `SceneFoldBody`를 `components/practice-chrome.tsx` 한곳에서 가져다 쓴다 — 화면마다 다시
만들면 간격과 색이 조금씩 어긋난다. 펼침 상태는 화면이 들고(`sceneOpen`), 본문은 누르는 줄 **아래**에 전폭으로 그린다
(`components/coach-waiting.tsx`, `app/coach.tsx`).

### 영상 출처

| 화면 | 출처 |
|---|---|
| `coach`의 분석 대기 | 보관함의 기기 복사본(`localCopyFor`) → 없으면 서버 재생 주소 |
| `coach` | `practice.videoUri` → 없으면 `practice.playbackUrl` |

## 개발용 UI 미리보기

영상 업로드와 Gemini 분석을 지나지 않고 연습 화면을 여는 통로. **개발 빌드에서만**
열린다 (`__DEV__`).

- 들어가는 곳: 설정 → `UI 미리보기 (개발용)`
- 딥링크: `actingapp://ui-preview`, `actingapp://ui-preview?go=<analyzing|coach>`

가짜 장면·가짜 연습은 `lib/ui-preview.ts` 에 있고, 서버에는 아무것도 보내지 않는다 —
화면이 읽는 모듈 스토어만 채운다.

접이식에 그릴 영상이 없으면 "다시 볼 수 있는 영상이 없어요" 만 떠서 화면이 고장난
것처럼 보인다. 그래서 테스트 패턴 4초(`assets/dev/sample-take.mp4`, 75KB)를 함께
둔다. 실제 테이크로 착각하지 않도록 일부러 색 막대 패턴을 쓴다.

**`__DEV__` 확인은 `lib/preview-video.ts` 한 곳에서만 한다.** 화면마다 가드를 두면
한 군데를 빼먹었을 때 배포 빌드에 가짜 영상이 뜬다.

## 웹과 맞춰야 하는 것

막힘 값(큰 갈래·세부)은 서버가 받는 값과 **글자까지 같아야 한다.** 값 목록은
[practice.start](../../../docs/specs/practice/start.md#규칙제약)에 있고, 앱은 `app/upload.tsx`·`lib/practice/types.ts`,
웹은 `blockage-flow.ts`가 들고 있다. 서버가 이 값으로 코치를 가르므로(분석/표현), 플랫폼마다 다른 값을 보내면 같은 배우가
기기에 따라 다른 질문을 받는다.

## 검증

검증 명령은 CI의 `mobile` 잡([ci.yml](../../../.github/workflows/ci.yml))을 따른다.

화면 확인은 시뮬레이터에서 위 딥링크로 한다.

```
xcrun simctl openurl booted "actingapp://ui-preview?go=coach"
xcrun simctl io booted screenshot out.png
```

터치를 명령으로 넣을 방법은 없다(`simctl` 에 tap 이 없고, `osascript` 좌표 클릭은
보조 접근 권한이 필요하다). 누르는 동작은 손으로 확인해야 한다.
