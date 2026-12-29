# practice.analyze 분석

[공통 규칙](../common.md) · [영역 개요](README.md)

- 도입: 0.1.0
- 화면: A10(분석 진행 — 앱은 SOMA-778부터 코치 화면 A11 안의 「영상 보는 중」), D6, D7, W6, M6, M6.3, W6.3-R
- 테이블: analyses, video_transcripts, ai_jobs

## 기능
시작된 회차의 영상을 서버가 분석해 관찰 기록을 만들고 받아쓰기를 남긴다. 화면은 작업 상태를 폴링해 대기·진행·완료·실패를 보여
주고, 완료되면 코치 대화로 넘어간다.

## 입력·출력
| 입구 | 입력 | 출력 | 오류 |
|---|---|---|---|
| `GET /v2/practices/{practice_id}/status` | practice_id | `PracticeStatus` 200(stage·close_reason·analysis_status·job) | `practice_not_found` 404 |
| `GET /v2/practices/{practice_id}/analysis` | practice_id | `PracticeAnalysis` 200(`{id, format, status, summary}`) | `analysis_not_found` 404, `practice_not_found` 404 |
| `POST /v2/practices/{practice_id}/cancel` | practice_id | `PracticeStatus` 200(stage closed) | `analysis_already_finished` 409, `practice_not_found` 404 |
| `AnalysisWorkerScheduler.poll` (회차를 만든 직후, 그리고 `ANALYSIS_WORKER_POLL_INTERVAL_SEC`(기본 2초)마다) | `pending`, 또는 lease가 지난 `running` analyze 작업, lease `ANALYSIS_LEASE_SEC`(기본 1800초) | analyses·video_transcripts 저장, 작업 succeeded | `gemini_timeout`·`unsupported_media`·`face_mosaic_unavailable`·`practice_not_found`는 즉시 `failed`, 바깥 의존 실패는 `pending`으로 되돌린다 |
| `AnalysisWorkerScheduler.sweep` (`ANALYSIS_SWEEP_INTERVAL_SEC`, 기본 60초) | 3회 시도한 `pending` 작업, 시도를 다 쓴 채 lease가 지난 `running` analyze 작업 | 작업 `failed`(앞서 적힌 failure_reason을 유지하고 없을 때만 max_attempts, lease가 지난 running은 max_attempts), analyze면 회차 closed. 이어서 코칭이 끝나 지우기로 한 영상을 파기한다([practice.start](start.md#규칙제약)) | — |
| `PushService.onAnalysisComplete` | 분석 완료 | 앱 완료 푸시(account.notification) | — |

## 상태
ai_jobs.status — 표는 [공통 규칙 「공통 상태」](../common.md#공통-상태). 이 기능의 analyze 작업은 즉시 실패(`gemini_timeout`·`unsupported_media`·`face_mosaic_unavailable`·`practice_not_found`)와
취소(failed/cancelled)를 일으킨다(아래 「규칙·제약」).

analyses.status — 분석 결과.

| 상태 | 들어오는 전이(조건) | 일으키는 기능 |
|---|---|---|
| ready | 분석 완료, 못 본 구간 없음 | practice.analyze |
| partial | 옛 분석에만 있는 값(legacy 관찰에 못 본 구간이 있던 것). 새로 생기지 않는다 | practice.analyze |

- 불변 조건: 회차당 하나(`uq_analyses_practice`). 완료 뒤 덮어쓰지 않는다. 같은 회차의 두 번째 완료는 무시된다.
- 끝 상태: 처음 저장한 값.

video_transcripts.status — 영상 단위 받아쓰기(원문·단어 시각·간격·처리 구간).

| 상태 | 들어오는 전이(조건) | 일으키는 기능 |
|---|---|---|
| ready | 옛 분석이 남긴 받아쓰기. 지금 분석은 만들지 않는다 | practice.analyze |
| reserved·failed | 스키마(`ck_video_transcripts_status`)에만 있고 코드는 쓰지 않는다(열린 질문) | — |

- 불변 조건: 영상당 하나(`uq_video_transcripts_video`) — 같은 영상의 첫 분석이 두 회차에서 동시에 끝나도 하나만 남는다. 영상 삭제·파일
  파기 때 함께 지운다(practice.library).
- 끝 상태: ready.

분석 결과 저장 → 회차 conversing, 최종 실패 → closed/analysis_failed, 취소 → closed/cancelled (정본: [practice.start](start.md#상태))

- 옛 기록의 못 본 구간은 채우지 않는다. legacy 관찰은 analyses.status partial로, video_record_v1 기록은 기록 안의
  `processing.status=partial`과 `missing_ranges`로 남아 있다.

## 규칙·제약
- analyses는 format으로 갈린다. 지금 분석은 빈 관찰을 legacy 형식(ObservationPack)으로 남긴다. video_record_v1은 옛 1층 분석의 기록
  전체를 jsonb 한 컬럼에 둔 것이고(id = record_id) 읽기만 한다. 둘 다 완료 뒤 덮어쓰지 않고 다른 형식으로 바꾸지 않는다.
- 분석 조회(`GET …/analysis`)는 공개 요약만 준다. legacy의 summary는 `ObservationPackResponse`, video_record_v1은
  `VideoRecordSummaryResponse`이고 전체 내부 원문·출처 목록은 내보내지 않는다. 새 분석이 없으면 옛 분석을 소유권을 확인해 읽는다.
  없는·남의 회차는 404 practice_not_found, 내 회차에 아직 분석이 없으면 404 analysis_not_found다.
- 앱은 들어오자마자 읽고, 분석 중이면 0.3초와 1초 뒤에, 그다음부터 4초마다 읽는다(분석이 대개 0.2초 안에 끝난다). 조회가 실패하면 4초 뒤에 다시
  읽는다. 웹은 10초마다 읽는다. 화면을 떠나면 조회만 멈추고 돌아오면 서버 상태부터 읽는다. 앱은 완료 푸시를 받는다(account.notification).
- 앱은 따로 된 분석 화면 없이 시작 직후 코치 화면으로 가서, 대화 자리에 코치 말풍선 모양의 「영상 보는 중」을 띄우고 기다린다(SOMA-778).
  `/v2/coach/start`는 분석이 끝나기 전엔 409 analysis_not_ready라 회차 단계가 대화(conversing)가 된 뒤에 대화를 연다. 그만두기·다시
  시도·앱 재실행 복구·완료 푸시는 그 안에서 같은 규칙으로 돈다. 옛 `/analyzing` 주소는 코치 화면으로 넘기기만 한다.
  지워졌거나 내 것이 아닌 회차(404)면 앱을 다시 켤 때 그 회차로 돌아오지 않는다.
- 「영상 보는 중」에서 뒤로 가거나(머리·안드로이드 뒤로 키) 「끝나면 알려 주세요」를 누르면 코칭 탭 첫 화면으로 간다(10-27). iOS 밀어서 나가기는 아래 화면으로 내려간다(SOMA-966).
  분석은 서버에서 계속되고 끝나면 완료 푸시가 온다. 아래 안내는 「화면을 나가도 분석은 계속돼요 · 보통 30초쯤 걸려요. 다 되면 알림으로
  알려 드릴게요.」다. 튜토리얼 예시와 실패 화면은 이 규칙 밖이다.
- 앱 코치 화면은 대화 위에 「AI가 본 장면 · …」 한 줄로 이 요약의 observed_scene(video_record_v1) 첫 문장을 보인다. 없으면(legacy·빈 값·404)
  줄을 숨긴다. 본 장면을 배우가 고치는 API는 없다 — 앱에 「고치기」 버튼을 두지 않는다(열린 질문).
- 실패 사유는 회차 응답의 `job.failure_reason`으로 내려간다(값 목록은 OpenAPI `PracticeJob`). `gemini_timeout`(시간 초과)·
  `unsupported_media`(영상이 아니거나, 길이를 읽지 못하거나, 화면이 너무 크거나, 너무 김)·`face_mosaic_unavailable`(얼굴 가린 사본을
  만들 수 없음)·`practice_not_found`(회차를 찾지 못함)는 즉시 failed다. 저장소·ETag 같은 바깥 의존 실패는 `external`·`unexpected`·`expected`로
  적고 다시 큐에 넣어 최대 3회다(적힌 사유가 없으면 `max_attempts`). 서버가 꺼지며 놓은 것은 `shutdown`, 취소는 `cancelled`, 탈퇴는
  `account_deactivated`다. `unsupported_media`는 같은 영상으로 다시 해도 실패한다.
  `gemini_parse_error`(답을 읽지 못함)는 옛 분석이 남긴 값이고 새로 생기지 않는다.
  같은 회차의 완료된 분석을 다시 돌리지 않는다.
- 서버는 내려받은 파일을 풀거나 모델에 보내기 전에 먼저 잰다. MP4·MOV로 읽히지 않거나 화면이 긴 변 4096px 또는 화소 9437184개(4096×2304)를
  넘으면 `unsupported_media`로 닫는다 — 파일이 작아도 큰 화면은 푸는 데 서버 메모리를 크게 쓴다. 폰이 찍는 4K(3840×2160, 4096×2160)는 받는다.
  소리의 표본율이 4,000~384,000Hz 밖이어도 `unsupported_media`다 — 기기는 8,000~192,000Hz로 녹음하고, 그 밖의 값은 소리를 바꾸는 데
  메모리를 수 GB 쓴다.
  잰 길이가 상한 5분을 여유 5초보다 더 넘어도 `unsupported_media`로 닫는다([practice.record](record.md#규칙제약)의 5분은 기기가 적은 값으로 본다).
  분석이 쓰는 길이는 기기가 적은 값이 아니라 이때 잰 값이다. 재는 도구가 멈추거나 없는 것은 영상 탓이 아니므로 다시 큐에 넣는다.
- 올리기가 끝날 때 서버가 같은 파일을 받아 첫 질문을 준비하고 있으면 분석은 다시 받지 않고 그때 잰 길이를 쓴다. 그 준비가 남아 있지 않거나
  (실패, 10분 지남, 다른 회차가 가져감, 서버가 다시 켜짐) 파일이 더 필요한 회차(얼굴 가리기, 1층 관찰)는 분석이 받는다.
- 앱의 실패 화면은 까닭에 맞는 버튼 하나를 준다. 상태를 못 읽었거나 만드는 데 실패했으면 「다시 시도」, 영상 형식이 맞지 않거나
  (`unsupported_media`) 다시 시도에 422 `video_not_ready`(영상이 이미 지워짐)가 오면 「다른 영상 고르기」로 새 연습을 시작하게 한다.
- 줄은 한 사람이 차지하지 못한다. 워커는 최근 한 시간에 분석을 적게 맡긴 사람의 작업부터 집고, 같으면 먼저 온 것부터 집는다. 실패해
  되돌아온 작업은 되돌아온 때에 줄을 선 것으로 본다. 한 시간 넘게 기다린 작업은 먼저 온 순서다.
- 게스트 하루 1회는 한국 시간 하루의 새 분석 요청 수와 영상 없이 시작한 대화 수의 합이다(코드 guest_daily_analysis_limit). 리딩 녹음으로
  시작한 회차는 세지 않는다. 같은 요청 id 재전송·워커 재시도·폴링은 세지
  않는다. 회원은 이 한도가 없다. dev 배포는 이 한도를
  끈다([DEPLOY-HOME §3](../../deploy/DEPLOY-HOME.md#3-actions와-일상-배포)).
- 무료 한도 플래그가 켜지면 Pro가 아닌 사람(게스트 포함)은 게스트 분석 한도 대신 하루 코칭 회차 3개 한도를 받고, 넘으면 429
  free_daily_coaching_limit이다. 정본은 [billing.subscription](../billing/subscription.md)과 [practice.start](start.md#입력출력)다.
- 명시적 취소("그만두기")는 failed/cancelled로 종결하고 늦은 완료·재큐를 받지 않는다. 화면 이탈은 취소가 아니다. 앱의 옛
  "분석 포기 = 연습 숨김"은 없앤다.
- 배포로 서버가 꺼지면 워커는 새 작업을 집지 않고, 하던 분석을 `ANALYSIS_WORKER_DRAIN_SEC`까지 기다린 뒤 끊어 pending으로 돌린다
  (사유 shutdown, 시도 수는 그대로). 다음 서버가 lease를 기다리지 않고 바로 다시 집는다.
- 작업을 집은 워커가 끝내지 못하고 죽으면(메모리 부족 종료, 종료 유예를 넘긴 강제 종료) lease(`ANALYSIS_LEASE_SEC`, 기본 30분)가
  지난 뒤 다음 워커가 그 작업을 다시 집는다. 시도 수는 집을 때마다 오른다. 세 번째 시도의 lease까지 지나면 정리가 작업을 failed/max_attempts,
  회차를 closed/analysis_failed로 닫아 배우가 다시 시도할 수 있다. 죽은 줄 알았던 워커가 뒤늦게 끝내면 토큰이 바뀌어 저장 전체가
  되돌아간다(「예외」).
- 분석이 전부 실패한 회차는 코치 대화를 열 수 없다([practice.coach](coach.md#예외)).
- 분석 작업은 영상 길이와 업로드
  무결성만 확인하고 영상 분석·받아쓰기 모델을 부르지 않는다. 코치가 원본 영상을 직접 받는다
  ([practice.coach 「Gemini 직접 영상 코칭」](coach.md#gemini-직접-영상-코칭)).

## 예외
- 워커의 lease가 다른 워커에게 넘어간 뒤 이전 워커가 완료: 저장이 전부 롤백된다.
- 탈퇴·이관 도중 완료: [공통 규칙 「저장 직전 재확인」](../common.md#저장-직전-재확인)대로 탈퇴면 결과 없이
  failed/account_deactivated, 이관이면 회원에게 결과·알림.
- 3회 모두 바깥 의존 실패: failed, 화면은 다시 시도 버튼(새 작업)을 준다.

## 검증 방법
- 시작 뒤 폴링: pending → running → succeeded로 바뀌고 analyses 1행(id = record_id, status ready)이 생긴다.
- 옛 video_record_v1 기록의 부분 실패: analyses.status ready, 기록의 processing.status partial, 누락 구간이 missing_ranges에 그대로 보인다.
- `gemini_timeout` 실패: 즉시 failed, 재큐 없음. 저장소 실패 1회: 재큐, 2회째 성공 → succeeded, 시도 수 2.
- 게스트 1회 요청 뒤 2번째 시작: 429 guest_daily_analysis_limit. 같은 요청 id 재전송: 세지 않는다. 자정 뒤: 된다.
- `unsupported_media`(영상이 아닌 파일·너무 큰 화면·너무 긴 영상): 즉시 failed이고 얼굴 가리기와 모델을 부르지 않는다. 3회 소진: failed, stage closed, "다시 시도"로 새 작업이 생기고 stage analyzing.
- 앱 실패 화면: `unsupported_media`는 「다른 영상 고르기」만 있고 누르면 새 연습 준비로 간다. 다시 시도가 422 `video_not_ready`면 영상이 지워졌다고
  말하고 같은 버튼으로 바뀐다(`coach-waiting.test.tsx`).
- 완료된 analyses의 record를 바꾸는 요청: 없다(불변). 완료되면 앱에 푸시가 온다(회차를 만든 지 1초 안에 끝난 것은 빼고).
- 이관 중 완료: 회원의 회차에 결과, 회원 폰에 푸시. 탈퇴 중 완료: 결과 없음, failed/account_deactivated.
- 취소: failed/cancelled, lease 없음, 늦게 온 완료는 거절. 분석 도중 그만둔 뒤 워커가 끝나도 analyses·video_transcripts가 늘지 않고
  영상 길이를 채우지 않으며 완료 푸시가 가지 않는다.
- 화면을 떠나고 돌아옴: 서버 상태를 다시 읽고 작업은 계속 돌았다.
- 전부 실패한 회차에서 코치 시작: 409.
- lease 만료 뒤 재선점 없이 완료: 저장된다. 재선점 뒤 이전 워커 완료: 롤백.
- 배포로 서버가 꺼질 때 분석 중: 작업은 pending/shutdown(시도 수 1)이고 다음 서버가 lease 전에 다시 집는다(시도 수 2).
- 집은 워커가 죽음: lease가 지나면 다음 워커가 다시 집어 끝낸다(시도 수 2, 회차 conversing). 세 번 모두 죽음: 다시 집지 않고 정리가
  failed/max_attempts, 회차 closed/analysis_failed.
- 파일만 파기한 영상의 분석 조회(활성 소유자): 200, 저장된 요약.
- 분석: 모델을 부르지 않고 끝나며(analyses는 빈 관찰) video_transcripts가 늘지 않는다.

## 범위 밖
- 대화 도중 재분석(PRD 「지금 하지 않는 것」).
- 분석이 전부 실패한 회차의 근거 없는 대화. 별도 제품 결정이다.
- 영상 전체를 손실 없이 텍스트로 복원한다는 보장.
- 멀티모달 파인튜닝(PRD 「지금 하지 않는 것」, ADR-010).

## 열린 질문
- video_transcripts의 reserved·failed는 스키마의 CHECK에만 있다. 코드는 분석 완료 때 ready만 `ON CONFLICT DO NOTHING`으로
  넣는다 — 동시 생성을 막는 것은 예약이 아니라 유일 제약이다. 예약을 구현할지 값을 지울지 정한다.

## 1층: 시간축이 있는 영상 기록 (SOMA-526)

정본은 `analyses.record`(format `video_record_v1`)의 `acttub.video_record.v1`이다. 정본은 분석 완료 후 덮어쓰지 않는다.

- 원본을 최대 30초 청크로 분석하고 지역 시각·ID를 원본 기준으로 조립한다. 청크마다 최대 6회 생성 예산을 독립적으로 둔다. 구조 오류는 재생성하고, 필요하면 최소 7.5초까지 분할한다. 앞 청크의 실패가 뒤 청크의 예산을 소모하지 않는다.
- 영상 파트에 6 FPS 샘플링을 명시하고 프레임 사이 미세 변화·추정 시각의 한계를 기록한다. LOW thinking으로 청크별 생성 예산을 유지한다. [Gemini 영상 문서](https://ai.google.dev/gemini-api/docs/video-understanding)의 기본 샘플링 한계를 고려한 설정이며 실제 영상으로 비용·시각 품질을 확인한다.
- 전체 대사, 발성·호흡·리듬·시선·얼굴·움직임·환경의 관찰, 변화가 없는 상태, 관찰 한계를 저장한다. 상위 15개 등의 개수 제한을 두지 않는다. 각 구간의 참조와 처음부터 끝까지의 시간축을 검증한다.
- 받아쓰기의 모든 단어 시각과 단어 사이 간격을 보존한다. 무음으로 단정하지 않고 `word_gap`으로 기록한다. ASR와 영상 대사가 충돌하면 양쪽을 보존하고 한계를 남긴다. 모델 추정 시각은 `estimated`, ASR 단어 시각은 `aligned`다.
- 부분 실패는 `processing.status=partial`, `processed_ranges`, `missing_ranges`와 한계로 기록한다. analyses.status는 ready로 둔다. 모든 청크가 실패하면 기존 분석 실패 흐름을 따른다.
- 영상 전체를 손실 없이 텍스트로 복원한다고 보장하지 않는다. 보이지 않거나 들리지 않는 부분은 설명을 만들어 채우지 않는다.

프롬프트·출력 스키마 파일은 [CONTRACT §8-5](../../../apps/api/CONTRACT.md#8-5-영상만-올리는-새-코칭-계약-soma-526)에 있다. 공개 응답은 위 「규칙·제약」의 분석 조회다.

### 대화 연속성을 위한 1층 규칙
- 대사 전체와 부정·조건·정정·호칭·말의 이어짐을 보존한다.
- 대사 속 사건과 실제 영상의 사건, 원문과 숨은 의도 추정을 구분한다.
- 청크의 원본 내 위치와 원본 길이를 제공하되 출력 시각은 청크 상대 시각을 유지한다.
- 녹음된 크기를 발성 문제로, 화면 밖 움직임을 행동 부재로 판정하지 않는다.
- 출력 계약은 유지한다. 새로운 의도·진단 필드를 만들지 않는다.
