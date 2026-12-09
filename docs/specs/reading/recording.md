# reading.recording 녹음

[공통 규칙](../common.md) · [영역 개요](README.md)

- 도입: 0.1.0
- 화면: R9(내 차례 녹음, R9.20 녹음 저장 못 함 표시, R9.23·R9.26 다르게 말한 대사와 내 녹음), R1.7·R4.8(삭제 확인), R4.9~R4.16(회차 상세의 녹음·재생), D18, D19, WR3
- 테이블: reading_recordings, reading_sessions, script_lines, account_cleanup_operations(ERD에 추가)

## 기능
회차에서 내 차례마다 기기가 마이크로 내 대사를 녹음해 줄 단위 파일로 서버에 올린다. STT가 있으면 전사와
원문 대조 결과를 함께 저장한다. 회차 상세에서 줄마다 다시 듣거나 내 대사를 이어 듣고, 회차나 대본을 지우면
함께 지워진다.

## 입력·출력
| 입구 | 입력 | 출력 | 오류 |
|---|---|---|---|
| `POST /v2/reading/sessions/{session_id}/recordings` | multipart `ReadingRecordingUploadForm`(request_id·line_id·attempt_no·audio·duration_ms·transcript_source, transcript·matched 선택), `X-Request-Id`(선택, 있으면 본문과 같아야 한다). 서버가 받아 m4a가 아니면 변환하고 객체 저장소에 올린 뒤 행을 만든다. 올릴 자리를 따로 받지 않는다 | `ReadingSessionRecording` 201(생성·대체), 200(같은 요청 재전송·더 작은 attempt_no, 현재 값) | `recording_too_long`·`recording_empty`·`invalid_line`·`recording_quota` 422, 칸 형태 422 배열, `session_not_found` 404, `audio_conversion_failed`·`storage_not_configured` 503, 25MB 초과 `upload_too_large` 413 |
| `GET /v2/reading/sessions/{session_id}`(재생) | `session_id` | `ReadingSession`의 `recordings`(줄 순서, 10분 서명 `playback_url`) 200 | `session_not_found` 404 |
| `DELETE /v2/reading/recordings/{recording_id}` | `recording_id` | 204, 객체는 삭제 장부로 | `recording_not_found` 404 |
| `ReadingRecordingCleanup.attempt`(대본·회차·녹음 삭제, 대체, 반영하지 못한 올리기의 커밋 직후), `AccountCleanupScheduler.run`(주기는 [account.withdraw](../account/withdraw.md#입력출력)) | 삭제 장부의 `reading_recording_delete` | 녹음 객체 삭제 | 실패하면 장부에 남아 재시도([account.withdraw](../account/withdraw.md#상태)) |
| 탈퇴·미이관 게스트 30일 파기(account.withdraw) | 그 사람의 녹음 행 | 보관 동의자만 행을 남기고 회차·줄 연결을 비움, 나머지는 행·전사 삭제와 객체 장부 | — |
| `AccountHousekeepingScheduler.run`의 탈퇴 3년 파기(매일, [account.withdraw](../account/withdraw.md#입력출력)) | 최초 탈퇴 뒤 3년 지난 보관 녹음 | 행 삭제와 객체 장부 | — |
| `RetranscribeWorkerScheduler`(`READING_RETRANSCRIBE_ENABLED=true`일 때만) | `queued`, 또는 임대가 지난 `running` 다시 받아쓰기 | 녹음의 transcript·matched를 채움 | 아래 「다시 받아쓰기」 |

## 상태
reading_recordings에는 상태 컬럼이 없다. attempt_no(1 이상)는 대체 순서를, transcript_source(stt·none)는 전사 출처를 가를 뿐이다.

reading_recording_retranscripts.status — 녹음 하나의 서버 다시 받아쓰기(아래 「다시 받아쓰기」).

| 상태 | 들어오는 전이(조건) | 일으키는 기능 |
|---|---|---|
| queued | 기기가 인식(stt)을 켰는데 받아쓴 글이 빈 녹음을 저장함. 같은 줄을 다시 녹음해 대체하면 끝 상태였어도 시도 수 0으로 다시 들어온다. 워커의 실패에 시도가 남음. 최근 24시간 한도에 닿아 워커가 놓음(시도 수를 1 되돌림) | reading.recording |
| running | 워커가 집음 | reading.recording |
| done | 받아쓴 글로 녹음의 transcript·matched를 채움 | reading.recording |
| silent·empty·too_long·too_short·stale | 소리가 작아 보내지 않음, 모델도 글이 없음, 1분 넘음, 1.5초 못 됨, 녹음이 바뀌었거나 녹음 주인이 탈퇴함 | reading.recording |
| failed | 시도를 다 씀, 또는 시도를 다 쓴 채 임대가 지남(`lease_expired`) | reading.recording |

- 불변 조건: 녹음당 하나(`recording_id`). 녹음이 지워지면 함께 지워진다(FK CASCADE).
- 끝 상태: done·silent·empty·too_long·too_short·stale·failed.

## 규칙·제약
- 앱은 인식기가 남긴 WAV 녹음을 올리기 전에 기기에서 세기를 맞춘다(SOMA-664). 전체 세기를 약 -20dB 로 키우되 최고점은 -1dB,
  키우는 폭은 6배까지이고, 거의 무음인 녹음은 키우지 않는다. 기기 상대역 목소리도 만든 직후 같은 방식(3배까지)으로 맞춘다.
  서버는 형식만 바꾸고 소리를 고치지 않는다.
- 녹음은 회차 속성 record(켬·끔)로 시작할 때 정한다. 앱은 늘 켬으로 시작하고(녹음 토글 없음, 마이크 권한이 없으면
  시작하지 못한다 — reading.session) 화면에 녹음 저장 안내를 두지 않는다. 리딩 중 내 차례는 늘 녹음돼 계정에 저장된다는
  것은 개인정보 처리방침에 적는다(법무 확인). 웹은 시작 화면이 "내 차례 녹음은 내 계정에 저장돼요"를 보여 주고, 마이크
  권한이 있으면 기본은 켬이며 quiz 방식도 켤 수 있고 끌 수 있다. 내 차례에만 녹음하고 상대역 재생·일시정지 중에는
  녹음하지 않는다. 웹 시작 화면은 "소리는 어디에도 안 나가요"라고 쓰지 않는다.
- 단위는 내 대사 줄 하나 = 파일 하나다. (reading_session_id, line_id)가 유일하다. 같은 줄을 다시 말하면
  (웹 quiz의 "다시") 새 녹음이 이전 것을 대체한다. 기기는 줄마다 시도 번호(attempt_no, 1부터 1씩)를 붙여 보내고,
  서버는 저장된 번호보다 큰 시도만 받아 대체하며(행 id는 그대로) 같은 번호는 같은 결과(멱등), 작은 번호는 무시하고
  200으로 현재 값을 돌려준다. 대체된 객체는 삭제 장부로 지운다. 시도마다 남기는 안은 저장량과 화면 복잡도 때문에
  0.1.0에서 택하지 않았다.
- 같은 요청 id의 재전송은 [요청 재전송](../common.md#요청-재전송)대로 새 녹음을 만들지 않고 200으로 현재 값을 돌려주며,
  총량 검사보다 먼저다. 유일 범위는 (user_id, request_id)다. 녹음은 본문 지문을 두지 않아 같은 id에 다른 본문이 와도
  422가 아니라 현재 값이다.
- 올리기: 내 차례가 끝나면 기기가 multipart 한 요청으로 request_id, line_id, attempt_no, 음성 파일, duration_ms,
  전사와 대조(있으면)를 보낸다. 서버가 검사·변환한 뒤 객체 저장소에 넣고 행을 만든다. 파일이 작아(수 초~수 분)
  서버 경유를 받아들이고 영상처럼 올릴 자리를 따로 받지 않는다. 올리기는 회차의 진행 상태와 분리된다. 다음 줄을
  막지 않고, completed 회차에도 소유권·줄·한도 검사를 통과하면 받는다(session_closed는 진행 저장에만).
  회차·대본이 지워졌거나 이관돼 주인이 바뀌었으면 404이고 녹음이 되살아나지 않는다([저장 직전 재확인](../common.md#저장-직전-재확인)).
  칸의 모양(필수·UUID·정수·값 목록, transcript_source가 none인데 전사·대조가 실림) 오류는 422 배열이다. `X-Request-Id`
  헤더는 reading.script와 같은 규칙이다. 요청 전체가 25MB를 넘으면 칸을 읽기 전에 413 upload_too_large다.
- 검사 순서: 크기·길이(422 recording_too_long) → 회차(404 session_not_found)·줄(422 invalid_line)·같은 요청 id(200
  현재 값)·같은 줄에 같거나 큰 attempt_no(200 현재 값) → 변환 → 객체 저장(스토리지 설정이 없으면 503
  storage_not_configured) → 최종 저장(같은 확인을 다시 하고 총량을 본다).
- 형식: 앱은 되도록 m4a(AAC)로 올리되 온디바이스 STT가 켜진 동안은 인식기가 저장한 파일을 그대로 올릴 수 있다. 웹은 브라우저가 내는
  형식(webm/opus 또는 mp4/aac)으로 올린다. 서버는 content_type을 보고 m4a(AAC)가 아니면(`audio/mp4`·`audio/m4a`·`audio/x-m4a`·
  `audio/aac`는 그대로 둔다) 올리는 자리에서 m4a로 바꿔 저장한다(영상에 쓰는
  ffmpeg, 내용은 읽지 않음). 저장 형식이 하나여야 이관 뒤 앱에서 웹
  녹음을 들을 수 있다. 변환에 성공한 m4a만 저장 완료다. 변환이 실패하면 503 audio_conversion_failed로 답하고
  행을 만들지 않으며 임시 객체를 정리한다. 기기는 같은 요청 id로 다시 시도한다. content_type·바이트 수(변환 뒤)·
  길이를 행에 둔다.
- 인식기 녹음은 기기가 지원할 때(`supportsRecording()`, Android 13+·iOS)만 켠다. 녹음이 켜진 회차인데 지원하지 않으면 그 회차는 받아쓰기 대신 녹음기로 받는다. 인식기 파일은 `audioend` 뒤에야 다 써지므로 최대 1.5초 기다려 가져간다. 비어서 버린 녹음은 `reading_recording_empty`(kind·reason·platform)로 센다.
- 독백(SOMA-597, [reading.session](session.md#규칙제약) 「독백」)은 문장마다 끊지 않고 한 번에 녹음한다. 파일은 녹음 조각마다 하나이고 그
  조각을 듣기 시작한 문장 줄에 올린다 — 보통은 첫 문장 줄 하나이고, 인식기가 스스로 끝났거나 180초에 이르러 이어 들은 조각은 그때 읽던 문장
  줄이다(같은 줄이면 시도 번호가 올라 대체된다). 전사는 싣지 않는다(문장 하나와 비교할 글이 아니다) — 문장별 말한 것은 진행 저장의 줄 결과로 간다.
- 객체 키는 사용자·회차·줄·요청 id로 만들어 재사용하지 않는다. 올렸지만 저장에 반영하지 못한 객체(최종 저장의
  거절, 재전송, 작은 시도 번호)는 삭제 장부에 넣는다. 같은 요청 id의 올리기가 겹치면 키가 같으므로, 그 키를 가리키는
  저장된 행이 있으면(먼저 저장된 행, 그 뒤 이관·줄 변경·탈퇴 보관을 거친 행 포함) 장부에 넣지 않는다.
- 한도: 파일 10,000,000바이트(올린 원본 기준), 길이 180초를 넘으면 422 recording_too_long. line_id가 그 회차의 구간
  안 내 대사 줄이 아니면 422 invalid_line. 계정당 총량은 저장된 바이트 합으로 회원 1,000,000,000바이트, 게스트
  100,000,000바이트이며 넘으면 기존은 보존하고 새 저장만 422 recording_quota다. 대체는 앞 녹음의 바이트를 빼고 센다. 이관으로 넘어도 보존한다. 숫자는
  성능·사용량 근거 없는 초기 한도다.
- 행에는 현재 소유자 user_id를 둔다.
- 전사 transcript는 기기 결과를 저장하고, 대조 matched는 서버가 저장할 때 전사를 그 줄 원문과 비교해 정한다. 기기가
  보낸 matched는 받기만 하고 쓰지 않는다(옛 앱 호환, 최소 지원 판을 올릴 때 걷는다). transcript_source는 stt(기기 STT)·none이고
  none이면 transcript·matched가 NULL이다. 입력하기(타이핑)로 한 대조는 녹음 행을 만들지 않고 회차의 line_results에만 남는다.
  matched는 정상 인식 뒤 대조 미달만 false이고 인식 불가·무발화·1,000자 초과는 NULL이다. 점수·거리는 저장하지 않는다.
  통과선과 대조 규칙은 [reading.memorization](memorization.md#규칙제약)과 같다.
- 재생은 짧은 서명 URL(10분)로 한다. `playback_expires_at`이 만료 시각이고 조회할 때마다 새로 만든다. 스토리지
  설정이 없으면 둘 다 null이다. 없는 녹음과 남의 녹음은 같은 404 recording_not_found다.
- 앱 회차 상세(R4.9~R4.16)의 "전체 듣기"는 내 대사 녹음을 줄 순서로 이어 튼다(R4.12). 「대본」은 "구간 전체 | 내 녹음만"
  두 탭이고 처음엔 늘 "구간 전체"다. 구간 전체는 회차 구간의 모든 줄(지문 포함)을 보이고 녹음이 있는 내 줄에 재생 버튼을,
  진행 중 회차면 이어 할 줄에 "여기부터 이어서"를 둔다. 내 녹음만은 녹음된 내 줄을 대사 번호·길이와 함께 보인다. 두 탭
  모두 matched가 false인 내 줄은 원문에서 다르게 말한 어절을 노랗게 칠하고 아래에 말한 것을 작게 둔다(칠하는 규칙은
  [reading.session](session.md#규칙제약)의 완료 화면과 같고, 칠할 어절은 회차 상세의 different_lines가 준다). matched가 true인 줄은 전사를 숨기고, transcript_source가 none인
  녹음은 표시 없이 녹음만 보인다. 녹음이 하나도 없으면 "이 회차에는 녹음이 없어요"(R4.16)다. 앱은 녹음을 듣기만 하고
  하나 지우기·다시 녹음이 없다. 녹음 삭제 API는 웹과 옛 앱이 쓰므로 남는다. 앱은 대본 줄(`GET /v2/reading/scripts/{id}`)과
  회차 녹음을 합쳐 그린다.
- 웹 회차 상세는 회차마다 "내 대사 N개 중 K개 녹음 · mm:ss · P%"(N = 구간 안 내 대사 수, K = 녹음된 줄 수)를 보여 주고,
  펼치면 줄 순서로 줄 원문·길이·재생·전사(있으면)가 나오며 "이어 듣기"가 내 대사 녹음을 순서대로 튼다. 개별 녹음
  삭제가 있다.
- 이관·삭제·탈퇴 때 행과 객체는 [영역 표](README.md#리딩-자료의-이관삭제탈퇴)를 따른다. 표와 다른 점:
  - 탈퇴 때 남기는 것은 "탈퇴 후 영상·녹음 보관·활용" 동의자의 녹음(음성과 전사)이고, 최초 탈퇴 시각부터 한국 시간
    달력 3년 남겨 영상과 같은 3년 파기가 지운다. 동의를 철회하면 함께 파기한다. 대본 원문·배역 이름은 보관 행에
    복제하지 않는다. 보관 행은 일반 API에서 보이지 않는다.
  - 동의하지 않은 사람의 전사는 녹음과 함께 지운다(영상 연습의 받아쓰기 보존 규칙과 다르다). (account.withdraw, ERD 변경)
- 다시 받아쓰기(`READING_RETRANSCRIBE_ENABLED`, 코드 기본 false, 배포 compose 기본 true): 기기가 인식(stt)을 켰는데 받아쓴 글이 빈
  녹음은 저장 뒤 서버가 다시 받아쓰도록 줄 세운다. 줄 세우기가 실패해도 녹음 저장은 성공이다. 인식을 쓰지 않은 녹음(none)은 건드리지
  않는다. 워커는 1분 넘는 녹음(too_long)과 1.5초 못 되는 녹음(too_short)은 보내지 않고, 녹음의 순간 최댓값이 기준(-30dBFS)보다
  작으면 보내지 않는다(silent). 그 밖에는 받아쓰기 모델(Gemini)로 보내 받은 글로 transcript를 채우고 matched를 다시 정한다. 하루 호출
  한도(`READING_RETRANSCRIBE_DAILY_LIMIT`)에 닿으면 다음 주기로 미룬다. 시도는 2회, 임대는 300초다. 녹음 객체와 행은 그대로 두고
  내용만 읽는다. 기준값은 `RetranscribeConfiguration`이 정본이다. 녹음 주인이 활성 계정이 아니면(탈퇴 뒤 남은 보관 녹음) 모델에 보내지
  않고 stale로 닫으며, 받아쓰는 사이에 탈퇴했어도 녹음의 transcript를 채우지 않는다([공통 「저장 직전 재확인」](../common.md#저장-직전-재확인)의 모델을 기다린 뒤의 저장).
  임대를 잃은 워커는 녹음을 고치지 않는다.

## 예외
- 올리기 실패(오프라인, 503): 기기가 파일과 요청 id를 들고 있다가 다시 시도한다. 회차가 끝난 뒤에도 남은 파일을
  이어서 시도하고, 앱을 다시 열어도 큐가 남는다. 7일 지난 파일은 버린다. 웹은 서버 저장이 끝나기 전에 탭을
  닫으면 "저장 중인 녹음이 있어요"를 알린다.
- 마이크 권한 거부: 앱은 회차를 시작하지 못한다. 웹은 record가 끔이고 화면에 녹음 표시가 없다.
- 같은 (회차, 줄)에 더 큰 시도 번호: 뒤 것이 남고 앞 객체는 삭제 장부에 들어간다. 같은 요청 id: 행 하나. 더 작은 시도
  번호가 늦게 옴: 무시되고 200 현재 값.
- 완료된 회차에 올리기: 검사를 통과하면 저장된다. 대본·회차가 지워진 뒤 늦게 온 올리기: 404이고 녹음이
  되살아나지 않는다. 이관 처리 중에 옛 게스트로 올리기: 옛 계정에 남지 않는다.
- 180초에 이르면 녹음을 멈추고 현재 줄은 그대로다. 파일이 10,000,000바이트를 넘으면 기기가 보내지 않는다. 앱은
  흐름을 막지 않고 위쪽 줄 가운데에 "녹음 1개 저장 못 함"을 잠깐 보이며(R9.20), 회차 상세에서 그 줄은 녹음이 없다.
  웹은 "이 줄 녹음은 너무 길어 저장하지 않았어요"를 보여 준다.
- 재생 URL 만료 뒤 재생: 기기가 목록을 다시 조회해 새 URL을 받는다.
- 변환 실패: 503 audio_conversion_failed, 행·객체 없음, 기기가 같은 요청 id로 재시도.
- 스토리지 설정이 없음: 올리기는 503 storage_not_configured, 회차 조회는 열리고 재생 주소만 null이다.
- 요청 전체가 25MB를 넘음: 413 upload_too_large, 행·객체 없음.
- 일시정지·상대역 재생 중: 마이크가 꺼져 있어 그 소리는 녹음에 없다.

## 검증 방법
- record 켬으로 회차를 시작해 내 대사 둘을 말함: reading_recordings 2행, 각 행의 line_id가 그 줄이고 user_id가 나이며
  객체가 있고 상대역 줄에는 행이 없다.
- 같은 줄을 "다시"로 다시 말함(attempt_no 2): 행은 하나, 객체 키가 바뀌고 이전 키가 삭제 장부에 있다.
- 같은 요청 id 재전송: 행 하나, 객체 하나. attempt_no 1이 attempt_no 2 뒤에 늦게 도착: 200이고 행은 2번 그대로다.
- 웹에서 webm/opus로 올림: 저장된 객체는 m4a이고 content_type이 audio/mp4다. 이관 뒤 앱에서 재생된다.
- 변환을 실패시킴: 503 audio_conversion_failed, 행·객체 없음. 같은 요청 id로 다시: 200.
- 소리가 들어 있을 수 없는 파일(변환 뒤 m4a 1,000바이트 미만, 예: 머리만 있는 258바이트 m4a·44바이트 wav): 422 recording_empty, 행·객체 없음. 앱은 올리기 전에 같은 판단으로 거른다(wav 9,600바이트·그 밖 2,000바이트·0.3초 미만은 보내지 않음).
- 10,000,001바이트 파일: 422 recording_too_long, 행 없음. 181초: 422 recording_too_long. 정확히 180초: 저장되고 녹음이 멈춘다.
- 총량 1,000,000,000바이트를 넘긴 회원의 새 녹음: 422 recording_quota, 기존 행 그대로. 게스트 100,000,000바이트 초과도 같다.
  이관으로 총량을 넘긴 회원: 기존은 모두 보이고 새 저장만 422.
- 구간 밖 줄 id 또는 상대역 줄 id: 422 invalid_line. completed 회차에 검사를 통과한 올리기: 201. 지워진 회차: 404.
- STT 없이 올리기: transcript_source none, transcript·matched NULL, 201. STT 인식 불가: matched NULL. 정상 인식 뒤 미달:
  matched false. 정상 인식 뒤 통과: matched true. 원문 "대사 7"에 전사 "안녕하세요"와 matched=true를 보냄: matched false.
  원문과 같은 전사에 matched=false를 보냄: matched true. 전사 " ... "나 1,001자: matched NULL.
- 녹음을 끈 회차: 행이 없다. 상대역이 읽는 동안의 소리: 내 녹음에 들어가지 않는다.
- 회차 조회: 줄 순서 녹음 목록에 재생 URL이 있다. 11분 뒤 그 URL: 실패. 목록 재조회: 새 URL.
- 앱 회차 상세: 처음 열면 "구간 전체" 탭이고 "전체 듣기"가 녹음 둘을 순서대로 튼다. 녹음 지우기·다시 녹음 버튼이 없다.
  matched false인 줄에 노란 어절과 말한 것이 보이고, matched true인 줄에는 전사가 없다.
- 웹 회차 상세: "내 대사 5개 중 2개 녹음 · 0:41 · 40%"처럼 수가 맞고 이어 듣기가 두 녹음을 순서대로 튼다.
- 개별 녹음 삭제 API: 그 행·객체가 없고 회차 진행·암기 상태는 그대로다.
- 앱에서 10,000,001바이트가 될 녹음: 올리지 않고 "녹음 1개 저장 못 함"이 잠깐 보이며 다음 줄로 그대로 이어진다.
- 회차 삭제 / 대본 삭제 / 보관 동의 없는 탈퇴 / 미이관 게스트 31일: 행·객체·전사가 없다.
- 보관 동의자 탈퇴: 행이 남고 user_id는 그대로, reading_session_id·line_id가 NULL, 객체·전사가 있다. 3년 뒤: 없다. 철회:
  없다. 보관 행은 일반 조회 API에 나오지 않는다.
- 객체 삭제가 계속 실패: 7일 뒤에도 장부에 키가 남고 운영자 알림이 있다.
- 웹 게스트가 녹음 둘을 남기고 앱으로 옮김: 앱의 회차 상세에 녹음 둘이 보이고 재생되며 user_id가 회원이다.
- 웹에서 마이크 거부 상태로 시작: 화면에 녹음 표시가 없고 행이 생기지 않는다.
- 일시정지 중에 말함: 녹음에 들어가지 않는다.
- 응답만 유실된 올리기를 재시도: 같은 녹음 하나. 이관 처리 중 옛 게스트로 올리기: 옛 계정에 행이 없다.
- 다시 받아쓰기를 켜고 stt·빈 전사로 녹음 저장: reading_recording_retranscripts queued 1행. 워커가 글을 받음: done, 녹음 transcript가
  차고 matched가 정해진다. 소리가 기준보다 작음: silent, 모델 호출 없음. 녹음 삭제: 다시 받아쓰기 행도 없다. 줄 선 채 보관 동의자가
  탈퇴: 녹음을 내려받지도 모델에 보내지도 않고 stale, 보관 녹음의 transcript는 빈 채다(`ReadingRetranscribeIT`).
- 앞 요청이 저장하기 전에 같은 요청 id로 다시 보냄(둘 다 객체를 올림): 201·200, 행 하나, 그 행의 객체가 있다. 겹친 사이에 이관·그 줄의
  배역 변경·보관 동의자 탈퇴가 있어 뒤의 것이 404·422로 끝나도 남은 행의 객체가 있다. 다른 줄로 겹친 재전송의 객체는 지운다(`ReadingRecordingIT`).

## 범위 밖
- 시도마다 녹음 남기기. 같은 줄은 마지막 시도 하나만 남는다.
- 이 기능 안의 서버 음성 분석. 서버가 녹음 내용을 읽는 일은 [README](README.md)의 목록(다시 받아쓰기, 발음 보고서, 리딩 녹음으로
  코칭 받기)뿐이다.
- 점수·거리 저장.
- 영상처럼 올릴 자리를 따로 받는 업로드.
- 옛 앱의 회차 전체 녹음 옮기기(reading.script).
