# 기능 스펙

기능 행동(권한·오류 코드·한도·응답의 뜻·상태 전이)의 정본이다(루트 CLAUDE.md 「조건부 정본」). 0.1.0 기준으로 쓰고,
구현 규칙은 [CONTRACT](../../apps/api/CONTRACT.md)의 같은 기능 절에 둔다. 코드와 어긋나면 코드를 확인해 틀린 쪽을 고친다.

기능마다 무엇을 하고, 실패하면 어떻게 되고, 어떻게 확인하는지를 적는 문서 묶음이다. 기능을 넣은 이유와 경위는
스펙에 두지 않고 팀 위키에 둔다.

요구사항은 경로에 판을 두지 않고 그 자리에서 고친다. 판은 기능의 `도입` 줄이 말하고, 지난 상태는
git 이력이 보관한다. 동작을 바꾸는 PR이 그 기능의 요구사항도 함께 고친다.

## 읽는 순서

[공통 규칙](common.md)을 먼저 읽고, 영역 폴더의 `README.md`(영역 개요와 영역 전체에 걸친 표) 다음에 기능 파일을 읽는다.
기능 목록은 각 영역 폴더의 파일이 정본이다. 기능 id(`account.login`)는 파일 첫 줄 제목에 있다.

| 영역 | 기능 |
|---|---|
| [계정](account/README.md) | [account.login 로그인·자동 가입](account/login.md)<br>[account.consent 동의 조회·변경](account/consent.md)<br>[account.profile 프로필](account/profile.md)<br>[account.portfolio 포트폴리오](account/portfolio.md)<br>[account.notification 알림 설정·발송](account/notification.md)<br>[account.logout 로그아웃](account/logout.md)<br>[account.guest 웹 체험과 앱으로 옮기기](account/guest.md)<br>[account.withdraw 탈퇴](account/withdraw.md)<br>[account.invite 친구 초대](account/invite.md) |
| [연습](practice/README.md) | [practice.record 촬영·보관](practice/record.md)<br>[practice.library 보관함](practice/library.md)<br>[practice.start 코칭 시작](practice/start.md)<br>[practice.resume 이어하기](practice/resume.md)<br>[practice.analyze 분석](practice/analyze.md)<br>[practice.coach 코치 대화](practice/coach.md)<br>[practice.note 연습 노트](practice/note.md)<br>[practice.journal 배우 일지](practice/journal.md)<br>[practice.memory 배우 기억](practice/memory.md)<br>[practice.feedback 이탈 설문](practice/feedback.md)<br>[practice.rating 앱 평가 요청](practice/rating.md) |
| [대본 리딩](reading/README.md) | [reading.script 대본 등록](reading/script.md)<br>[reading.cocreate 찍을 대사 같이 만들기](reading/cocreate.md)<br>[reading.cast 배역](reading/cast.md)<br>[reading.session 리딩 회차](reading/session.md)<br>[reading.recording 녹음](reading/recording.md)<br>[reading.memorization 암기](reading/memorization.md)<br>[reading.cloud-voice 고품질 목소리](reading/cloud-voice.md)<br>[reading.pronunciation 발음 보고서](reading/pronunciation.md)<br>[reading.voice-coaching 리딩 녹음으로 코칭 받기](reading/voice-coaching.md)<br>[reading.acti-chat 액티한테 질문하기](reading/acti-chat.md) |
| [챌린지](challenge/README.md) | [challenge.create 개설](challenge/create.md)<br>[challenge.browse 둘러보기·랭킹](challenge/browse.md)<br>[challenge.entry 참여](challenge/entry.md)<br>[challenge.react 좋아요·저장·댓글](challenge/react.md)<br>[challenge.block 사용자 차단](challenge/block.md)<br>[challenge.report 신고](challenge/report.md)<br>[challenge.ai-report AI 리포트](challenge/ai-report.md)<br>[challenge.notification 챌린지 알림·알림함](challenge/notification.md) |
| [앱 공통](app/README.md) | [app.poster 공지 포스터](app/poster.md)<br>[app.audition 오디션 공고 모아보기](app/audition.md)<br>[app.support-inquiry 웹 문의하기](app/support-inquiry.md)<br>[app.ads 광고 칸](app/ads.md)<br>[app.config 앱 설정](app/config.md)<br>[app.blog 웹 블로그](app/blog.md)<br>[app.admin-ops 운영 조회](app/admin-ops.md) |
| [결제](billing/README.md) | [billing.pg-review PG 심사 전용 테스트 결제](billing/pg-review.md)<br>[billing.subscription 앱 ACTTUB Pro 정기결제](billing/subscription.md) |
| [커뮤니티](community/README.md) | 게시판 규칙은 영역 README 하나에 둔다<br>[community.messages 배우끼리 1:1 메시지](community/messages.md)<br>[community.partner-recruit 연습 파트너 모집](community/partner-recruit.md) |

## 쓰는 법

기능 하나가 `<영역>/<기능>.md` 파일 하나이고, 아래 틀을 따른다. 열린 질문을 뺀 절은 모두 필수이고 이 순서로 쓴다.
열린 질문은 있을 때만 붙인다.

```markdown
# <영역>.<기능> <기능 이름>
- 도입: <판>
- 화면: <pen 화면 번호>
- 테이블: <ERD 테이블명>

## 기능
## 입력·출력
## 상태
## 규칙·제약
## 예외
## 검증 방법
## 범위 밖
## 열린 질문
```

- **id**: `<영역>.<기능>`, 영문 소문자와 하이픈만 쓴다. 이슈·테스트·ADR에서 이 id로 가리킨다.
- **도입**: 이 기능 id가 요구사항에 처음 들어간 판. 이미 있던 기능도 이 문서 묶음이 시작된 0.1.0으로
  적는다. 뒤에 규칙이 바뀌어도 이 줄은 그대로 둔다.
- **진행**: 판에서 뺀 기능에만 `- 진행: 후속`을 적는다. 버린 요구사항은 지우고 git 이력에 맡긴다.
- **결정 기록**: 이 기능에 닿는 ADR 번호. 있을 때만 적는다.
- **화면**: pen 파일의 화면 번호. 예: A1.2, A8.1. 아직 없으면 비워 둔다.
- **테이블**: ERD의 테이블명. 이 줄로 요구사항이 없는 테이블을 찾는다.
- **기능**: 무엇을 하는지 한두 문장. 배우가 보는 동작으로 쓴다.
- **입력·출력**: 기능의 입구를 표 하나로 적는다. 필드 전체는 옮기지 않고 `apps/api/spec/openapi.json`의
  스키마 이름으로 가리킨다. HTTP가 아닌 입구(예약 작업·비동기 작업·푸시)도 같은 표에 적고, 입구가 없으면
  "없음 — <이유>"라고 쓴다. 오류 칸에는 그 기능의 오류만 적는다. 426, 게이트의 401·403·429, 탈퇴와 겹친 쓰기의 403은
  [공통 규칙](common.md)이 정본이라 되풀이하지 않는다(게스트의 `member_only`는 적는다).

  | 입구 | 입력 | 출력 | 오류 |
  |---|---|---|---|
  | `POST /v2/practices` | 헤더·필수 필드 | `Practice` 201 | `video_not_ready` 422, … |
  | `AnalysisWorkerScheduler.poll` (주기 설정값) | `pending` 분석 작업 | 분석 결과 저장 | 3회 실패 시 `failed` |

- **상태**: 이 기능이 다루는 행이 거치는 상태다(DDD의 aggregate 생애). 상태 표는 그 행을 **만드는 기능
  한 곳**에만 두고 정본으로 삼는다. 상태를 바꾸기만 하는 기능은 자기가 일으키는 전이 한두 줄과 정본 링크를
  적는다. 다루는 상태가 없으면 "없음"이라고 쓴다.

  | 상태 | 들어오는 전이(조건) | 일으키는 기능 |
  |---|---|---|
  | analyzing | 시작, 닫힌 회차 재시도 | practice.start |

  표 아래에 불변 조건(예: 묶음당 closed가 아닌 회차는 하나 — `uq_practices_open_root`)과 끝 상태를 적는다.
- **규칙·제약**: 지켜야 할 규칙과 기술 경계(한도·시간·권한). 락 순서·트랜잭션 경계·원장 같은 구현 규칙은 스펙에
  두지 않고 [CONTRACT](../../apps/api/CONTRACT.md)의 해당 기능 절(§6-5 이후)에 둔다.
- **예외**: 실패·중단·되돌리기·탈퇴 같은 엣지 케이스에서 어떻게 되는지.
- **검증 방법**: 수용 기준이다. 항목마다 무엇을 넣으면 무엇이 나와야 하는지 한 쌍으로 쓴다.
- **범위 밖**: 이 기능에서 하지 않는 것. 에이전트가 넘치게 만드는 것을 막는 선이다. 없으면 "없음"이라고 쓴다.
- **열린 질문**: 정해지지 않았거나 문서와 코드가 어긋난 것. 해소하면 지운다.

영역 README에는 영역 개요, 영역 전체에 걸친 표, 그리고 「용어」 표를 둔다. 「용어」 표는 코드·문서·이슈에서 쓰는
이름과 뜻, 피할 말만 담는다. 그 개념의 규칙은 기능 파일이 정본이다.

(결정 필요)가 붙은 문장은 권장안이다. 사용자가 정하면 표시를 떼고 그 문장이 규칙이 된다. 구현은
표시가 떼진 문장만 따른다.

기능 하나가 끝난 기준: 필수 절이 순서대로 있고, 테이블 줄의 이름이 전부 마이그레이션에 있고, 검증 방법의 각
항목이 입력과 기대 결과 한 쌍이고, (결정 필요)가 남아 있지 않다. 문서 묶음이 끝난 기준: 마이그레이션이 만든
테이블이 모두 어느 기능의 테이블 줄에 나온다. 구현이 끝난 기준: 검증 방법의 항목마다 테스트 하나가 대응한다.
