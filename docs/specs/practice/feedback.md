# practice.feedback 이탈 설문

[공통 규칙](../common.md) · [영역 개요](README.md)

- 도입: 0.1.0
- 화면:
- 테이블: practice_feedback

## 기능
코치 대화나 노트 화면에서 나갈 때 묻던 한 줄 소감이다. 이제 새로 묻지도 받지도 않는다. 전에 받은 소감은 운영자가 피드백 조회로
보고, 함께 남긴 연락처는 90일이 지나면 지운다.

앱은 0.1.2부터 이 설문 대신 [practice.rating](rating.md)을 쓴다(SOMA-494). 전에 기기에 남은 못 보낸 답은 앱을 켤 때 지운다.

## 입력·출력
| 입구 | 입력 | 출력 | 오류 |
|---|---|---|---|
| `GET /v2/admin/feedback` (운영, `ADMIN_OPS_TOKEN`) | 선택 `limit`(1~100, 기본 50)·`exclude_actors`(팀으로 볼 배우 가명, 쉼표)·`include_team` | `AdminFeedbackPage` 200(`{items, limit, has_more}`). 이탈 설문과 노트 평가(practice.note), 리딩 회차 평가(reading.session, `kind=reading_rating`·`source=reading`·`rating` good·bad)를 최신순 한 목록으로. 리딩 평가는 마지막으로 고친 시각으로 줄을 서고 `reading_session_id`·`reading_mode`·`reading_record`만 싣는다(다른 종류는 셋 다 null). 대본·대사는 `GET /v2/admin/reading-sessions/{id}`에서만 읽는다 | 토큰이 다르면 401, 값 오류 422(배열) |
| `ExitSurveyContactScheduler.run` (`EXIT_SURVEY_CONTACT_PURGE_INTERVAL_MS`, 기본 하루) | 접수한 지 90일이 지난 연락처 | 연락처 NULL | 실패하면 보고하고 다음 실행에 다시 비운다 |

## 상태
없음. 접수한 행은 연락처를 비우는 것과 주인이 바뀌는 것 말고는 달라지지 않는다.

## 규칙·제약
- 새 설문을 받는 주소는 없다. 전에 받은 행은 사람·회차·화면(coach·report)·계기(x·leave·back)·본문·연락처를 가진다. 본문이 없는 행은
  쓰지 않고 나간 것이다(dismissed).
- 연락처는 접수 90일 뒤 지운다. 탈퇴와 연습 삭제 때는 바로 지운다([연습 README 「연습 자료의 이관·삭제·탈퇴」](README.md#연습-자료의-이관삭제탈퇴)).
  연락처를 지워도 본문은 남는다.
- 게스트의 자료를 회원에게 옮기면 설문 행도 모두 회원의 것이 된다.
- 운영 피드백 조회: 한 항목은 `id`·`kind`(exit_survey·note_rating)·`created_at`·`actor`·`is_team`·`body`·`rating`·`status`·`source`·
  `trigger`·`practice_id`를 항상 싣고 해당 없는 값은 null이다. 설문은 body 유무에 따라 status answered·dismissed, source는 coach·report다.
  평가는 한 줄을 body, 평가 값을 rating, source를 practice_note로 낸다. 정렬은 `created_at DESC, kind ASC, id ASC`라 같은 시각에도 고정된다.
  배우는 `배우 ` + md5(user_id) 앞 8자리로만 보이고 연락처·원본 user id·이메일은 싣지 않는다. 팀 계정(운영 제외 이메일·제외 배우)은
  기본으로 빼고 `include_team=true`일 때만 넣어 `is_team=true`로 표시한다. 이 자유 입력은 이 실시간 조회로만 본다 — ops-core JSON·백업
  스냅샷·git 산출물에는 본문이나 평가 한 줄을 넣지 않는다.

## 예외
- 설문을 띄우던 옛 앱이 기기에 밀린 접수를 보내면 404다. 앱은 그 접수를 버리고 화면에는 아무것도 띄우지 않는다.

## 검증 방법
- 접수한 지 90일이 넘은 행: 연락처가 NULL이 되고 본문은 남는다. 꼭 90일째인 행: 그대로다.
- 탈퇴: 연락처 NULL, 본문은 남고 user_id는 deactivated 계정.
- 이관: 설문 행이 회원 것이 된다.
- 운영 피드백 조회: 본문이 있는 설문은 answered, 없는 설문은 dismissed로 보이고 연락처는 어디에도 없다.

## 범위 밖
- 새 설문 받기.
- 홈 의견·스토어 평점·노트 평가([practice.note](note.md)).
