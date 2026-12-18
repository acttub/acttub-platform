# Grafana Cloud 모니터링 적용·확인 절차

이 문서는 모니터링의 Cloud 설정을 적용하고 확인하는 절차다. 구성의 범위와 홈서버 쪽 수집은
[수집 구성](../../deploy/monitoring/README.md#범위)을 따른다.
로컬 구현·검증과 **실제 Cloud/Slack 확인은 별개**다. Cloud stack·사용자 권한·Free 플랜·PDC 연결·Slack 수신을 확인하기 전에는 운영 적용 완료로 기록하지 않는다.

## 저장소 설정과 도구

선언 파일과 도구는 [`deploy/monitoring/cloud`](../../deploy/monitoring/cloud)에 있다. **레포 파일이 정본**이고, `apply.py`가 그 내용을 Cloud에 맞춘다.
2026-09까지 쓰던 Terraform과 그때의 로컬 검증 기록은 팀 위키 `research/2026-09-13-grafana-cloud-terraform-local-verification`에 있다.

## 관리 범위와 복구

`apply.py`는 아래 객체만 uid 기준으로 만들거나 덮어쓴다. **이 밖의 Cloud 설정은 바꾸거나 지우지 않는다.**

- `acttub-monitoring` 폴더와 동명 규칙 그룹(그룹 전체를 `rules.json` 기준으로 교체하므로 UI에서 이 그룹에 추가한 규칙은 사라진다)
- `acttub-service`/`acttub-operations`/`acttub-infrastructure` 대시보드
- `acttub-health-<환경>` 외부 점검. `health_origins`에서 뺀 환경의 점검은 `checks_unmanaged`로 보고만 하고 지우지 않는다
- `acttub-slack` 알림 템플릿(`slack.tmpl`). 수신점은 webhook을 담고 있어 쓰지 않는다. 규칙이 쓰는 수신점이 없으면 `contacts_missing`으로 보고하고 `apply`는 쓰기 전에 멈춘다. 수신점이 이 템플릿을 부르지 않으면 `contact_unwired`로 보고만 한다

규칙의 `unit`(`%`·`초`·`°C`·`건`·`회`·`개`, 0/1 신호는 빈 값)으로 Slack의 관측값 표기(반올림·단위)와 `기준` 문구를 만든다. `condition`이 `<제목>: 관측값 …` 형태면 제목·기준과 겹치므로 본문에서 빼고, 설명이 담긴 문장일 때만 `조건`으로 보인다.

`acttub-local-prometheus` 데이터 소스(PDC), Slack 수신점 `acttub-monitoring-slack`·`acttub-monitoring-slack-dev`, Synthetic Monitoring 초기화는 **처음 한 번 사람이 만든다**(아래 절). `apply.py`는 이들이 있는지만 확인하고 없으면 쓰기 전에 멈춘다. 전체 `notification_policy`는 만들지 않는다. [전체 정책 트리는 하나의 리소스](https://grafana.com/docs/grafana/latest/alerting/set-up/provision-alerting-resources/file-provisioning/)여서 다른 정책을 덮을 수 있기 때문이다. 각 규칙의 `notification_settings`로 환경별 Slack 수신점에 직접 연결한다(`apply.py`의 `RECEIVER`). dev 규칙은 `acttub-monitoring-slack-dev`(#개발-점검)로, prod 규칙과 두 환경이 함께 쓰는 shared 규칙(호스트·수집·데이터 소스·토큰)은 `acttub-monitoring-slack`(#운영-장애)으로 간다.

직접 통지의 `group_by`는 `alertname`·`grafana_folder`에 `environment`·`site`·`datasource`를 더한다. **서로 다른 규칙을 하나의 알림으로 합치는 구성은 아니다.** 공유 exporter·호스트·데이터 소스 문제는 원인별 공유 규칙으로 만들고, 수집 장애가 개별 서비스 규칙을 정상으로 바꾸지 않게 한다.
`group_wait=10s`, `group_interval=1m`, `repeat_interval=1h`이며 복구 메시지를 보낸다.

적용 전 `apply.py`는 같은 uid의 규칙이 다른 그룹에 있거나 소유 대시보드가 다른 폴더에 있으면 멈춘다. 적용 직전에 Cloud를 다시 읽어 그 사이 바뀌었으면 멈추고, 적용 뒤 다시 읽어 차이가 남으면 실패로 끝난다. Cloud UI/API의 동시 편집까지 잠그지는 못하므로 적용 중 같은 객체를 따로 편집하지 않는다.

**복구**: 코드 복구는 직전 커밋으로 되돌린 뒤 다시 `apply`한다. 적용 직전 Cloud 상태는 `.backups/before-<UTC>.json`(0600, Git 제외)에 있다. 이 파일은 조사·수동 복원용이며 모니터링 복구에 앱 DB 복원이나 Prometheus 볼륨 삭제를 섞지 않는다.

## 처음 한 번 사람이 준비하는 것

1. Grafana Cloud stack이 실제 **Free 플랜**인지 확인한다. 체험판·Pro 전환, 초과 사용 설정이 없는지 계정 화면에서 본다.
2. 세 사람이 각자 개인 계정으로 접속하고 stack 권한은 **Admin 1명, Viewer 2명**이다. [Portal 역할과 stack 역할은 연결될 수 있다](https://grafana.com/docs/grafana-cloud/platform/security-and-account-management/security-and-access/authentication-and-permissions/).
3. `apply.py`용 stack 서비스 계정 토큰을 **만료 기한을 두고** 만든다. 폴더·대시보드·알림 규칙·알림 템플릿 쓰기와 데이터 소스·수신점 조회가 필요하다(2026-09-14부터 `acttub-setup` 서비스 계정을 쓴다). Synthetic Monitoring은 stack의 SM 데이터 소스 프록시로 호출하므로 별도 SM 토큰은 없다.
4. Synthetic Monitoring을 초기화하고 **공개 probe ID 한 개**와 수집 중인 **Cloud Metrics 데이터 소스 UID**를 `cloud.json`에 적는다(현재 probe 13 Seoul, `grafanacloud-prom`).
5. PDC network를 만들고 [공식 PDC 절차](https://grafana.com/docs/grafana-cloud/observe-and-act/connect-externally-hosted/private-data-source-connect/configure-pdc/)대로 agent를 준비한다. 대상은 `prometheus:9090`만 허용한다. Cloud에 Prometheus 데이터 소스를 uid `acttub-local-prometheus`, URL `http://prometheus:9090`, 해당 PDC network, 기본 데이터 소스 아님으로 만든다. 수집 구성은 [홈서버 배포 문서](DEPLOY-HOME.md)와 `deploy/monitoring` 절차를 따른다.
6. **#운영-장애** webhook은 Slack 앱 `acttub-monitoring`의 Incoming Webhooks에서 만든다. **#개발-점검** webhook은 GitHub 비밀값 `SLACK_WEBHOOK_DEV_CHECK`와 같은 것(Slack 앱 `acttub-deploy`)을 쓴다. Grafana의 Alerting > Contact points에서 통합이 Slack인 수신점을 webhook마다 하나씩 만든다. #운영-장애는 이름 `acttub-monitoring-slack`, #개발-점검은 `acttub-monitoring-slack-dev`다. 둘 다 제목은 `{{ template "acttub.slack.title" . }}`, 본문은 `{{ template "acttub.slack.text" . }}`, 복구 메시지 켬. 템플릿 내용은 `apply.py`가 올린다. 실제 대상 채널은 webhook이 정한다.
7. 로그를 보내려면 stack의 Loki URL·User를 확인하고 `logs:write`만 가진 access policy 토큰을 만료 기한을 두고 만든다. 홈서버에 넣는 순서는 [수집 구성 「dev에 처음 켜는 순서」](../../deploy/monitoring/README.md#dev에-처음-켜는-순서)다.
8. [매일 차이 확인](#매일-차이-확인)용으로 stack 서비스 계정 `acttub-drift-check`를 basic 역할 Viewer로 만들고, 만료 기한을 둔 토큰을 GitHub Actions 비밀값 `GRAFANA_READ_TOKEN`에 넣는다. Viewer로 충분한 것은 `acttub-monitoring` 폴더가 Viewer에게 보기를, PDC·Synthetic Monitoring 데이터 소스가 Viewer에게 Query 권한(`datasources:read`·`datasources:query`)을 주기 때문이다. 6번의 #운영-장애 webhook은 비밀값 `SLACK_WEBHOOK_OPS_ALERT`에도 넣는다.

토큰은 레포 밖 권한 `0600` 파일이나 비밀 관리 도구에서 환경변수로 공급한다. 셸의 `set -x`, 명령행 인수, 스크린샷, PR·로그에 토큰을 남기지 않는다. PDC signing token·환경별 수집 토큰은 홈서버 측에만 둔다.

## 적용 명령

먼저 레포 루트에서 토큰 없는 검증을 실행한다. Python 3.9 이상과 promtool 공식 배포본을 받을 HTTPS 연결이 필요하다.

```sh
deploy/monitoring/cloud/check.sh
```

토큰을 공급한 터미널에서:

```sh
cd deploy/monitoring/cloud
export GRAFANA_TOKEN="$(cat ~/.config/acttub/grafana-token)"   # 0600 파일
python3 apply.py diff     # 바뀔 폴더·규칙 uid·대시보드·점검·템플릿과 수신점 상태를 출력한다. 아무것도 쓰지 않는다
python3 apply.py apply    # 같은 차이를 반영하고, 적용 뒤 차이가 없는지 다시 확인한다
```

`diff`가 `No changes.`이면 Cloud와 레포가 같다. 규칙·대시보드를 바꾸는 PR은 머지 뒤 `apply`까지를 한 묶음으로 본다.
수집기를 더하거나 바꾸는 PR은 홈서버 새 릴리스 적용([수집 구성 「버전·검증·적용·복구」](../../deploy/monitoring/README.md#버전검증적용복구))까지
같은 묶음이다. Cloud `apply`를 먼저 하면 서버에 아직 없는 수집 대상을 새 `collect-*` 규칙이 경고하므로 서버 적용 누락이 드러난다.
두 단계를 모두 빠뜨리면 아무 경고도 없다.

### 환경 고르기

`cloud.json`의 `health_origins` 키가 외부 점검·환경별 규칙·대시보드 환경 선택의 공통 기준이다. `dev`·`prod` 중 하나 또는 둘 다를 허용하며 빈 객체와 다른 환경 이름은 거절한다. 수집 설정의 `config.environments`도 같은 환경 집합으로 맞춘다.

두 환경이면 대시보드 셋과 환경마다의 규칙·점검, 공유 규칙을 만들고 화면 기본값은 prod다. 한 환경이면 다른 환경의 점검·규칙·화면 선택값을 만들지 않는다. 환경을 빼면 그 환경 규칙은 그룹 교체로 사라지지만 외부 점검은 남으므로, 점검 삭제는 사용량과 복구를 따로 검토해 사람이 한다.

### 매일 차이 확인

`.github/workflows/grafana-drift.yml`이 매일 09:30 KST에 dev의 이 폴더로 `apply.py check`를 돌린다. `check`는 `diff`와 같은 JSON을 찍고, 값이 있는 항목이 하나라도 있으면 종료 코드 2로 끝난다. `diff`의 `No changes.`와 달리 `contacts_missing`·`contact_unwired`·`checks_unmanaged`도 차이로 센다. 수신점이 없어지면 알림이 Slack에 가지 않기 때문이다.
같으면 조용히 끝난다. 다르면 다른 항목을, 확인이 실패하면 그 사실을 #운영-장애에 보낸다. 차이를 받으면 `diff`로 보고 `apply`로 맞춘다. 화면에서 일부러 고친 것이면 레포에 먼저 옮긴다.
쉬던 stack은 첫 요청에 503을 주고 깨어나므로, 읽기 요청이 502·503·504를 받으면 `apply.py`의 `READ_RETRY_SECONDS`만큼 기다렸다가 다시 묻는다. 그래도 실패해야 알리므로, 503 통지는 깨어나기를 기다린 뒤에도 응답이 없었다는 뜻이다.
토큰은 Viewer 서비스 계정 것이라 Cloud를 바꾸지 못한다. 만료되면 확인이 HTTP 401로 실패해 같은 채널로 알리므로, [처음 한 번 사람이 준비하는 것](#처음-한-번-사람이-준비하는-것) 8번대로 다시 발급한다. 손으로 돌릴 때는 `gh workflow run grafana-drift.yml`이다.

## 외부 점검과 예산

HTTP Basic 점검은 공개 `https://<환경 origin>/health`에 GET을 보낸다. 위치는 `cloud.json`의 probe, 간격·제한 시간은 `apply.py`가 정하고, redirect 금지, HTTPS 및 HTTP **200**만 성공이다.
Basic 점검은 JSONPath 대신 RE2 정규식을 지원하므로, `HealthResponse`의 기존 고정 JSON 순서와 타입 전체를 확인한다. 최상위 `status="ok"`와 services/model/keep_alive/commit의 유효한 형상을 요구하며 HTML·중첩 status·중복 키·깨진 JSON을 통과시키지 않는다. health 계약의 필드나 직렬화 순서를 바꾸면 이 선언과 검증도 함께 갱신한다.

계획량은 `선택한 주소 수 × 1 위치 × 60회/시간 × 24시간 × 31일`이다. dev만 선택하면 **44,640회**, 두 환경이면 **89,280회**이며 월 100,000회 기준 여유는 각각 **55,360회**, **10,720회**다. `apply.py`는 이 계획량이 월 100,000회를 넘는 설정을 거절한다. [현재 공개 가격표](https://grafana.com/pricing/)와 실제 stack 사용량을 함께 확인한다.
추가 위치 1곳은 같은 양을 더하므로 두 환경을 두 위치로 늘리면 178,560회가 된다. 새 주소·수동 시험·기존 다른 SM 점검도 실제 사용량에 더한다. 한도 초과 시 중단/재개 동작은 이 로컬 검증으로 확인하지 않았다.

외부 장애 시간 예산은 다음 점검까지의 간격 + 세 번째 실패까지의 점검 + 요청 제한 시간 + 다음 규칙 평가까지의 간격 + 통지 묶음 대기의 합이다. 현재 설정으로 **설계상 최대 약 4분 20초**다. 전송/Cloud 지연은 실제 Slack 수신으로 확인하며, 5분 이내 수신하지 못하면 완료로 판정하지 않는다.
SM의 사용자 label에 `label_` 접두어를 붙이는 기본 tenant도 있으므로 외부 규칙은 선택한 환경의 고유한 `job="acttub-health-<환경>"`로 대상을 찾고 규칙에 환경 label을 명시한다. tenant의 label 모드를 바꾸지 않는다.
Cloud 외부 점검의 보관 기간(Free 플랜 14일)은 로컬 Prometheus의 보관 기간([수집 구성](../../deploy/monitoring/README.md#구성))과 다르다. 로컬 지표는 Cloud로 복제하지 않는다([하지 않는 것](../../deploy/monitoring/README.md#범위)).

## service

알림 기준값과 지속 시간은 `rules.json`이 정하고 Slack 메시지의 조건 문구에도 실린다. 아래는 규칙 이름(`key`)으로 가리킨다.

서비스 전체 화면은 공개 health, 요청량·5xx·평균·p95(응답시간을 빠른 순서로 놓았을 때 95% 지점), 활성 알림, 마지막 갱신 시각을 보여 준다.
API 요청량은 HTTP 재요청·폴링·멱등 응답 재사용도 포함한다. 일반 API 지연은 실제 `latency_class="ordinary"`만 사용해 health·metrics와 분석·코치·AI 음성·대본 생성의 장시간 경로를 제외한다.
클라이언트 버전별 요청 수는 `acttub_http_requests_by_client_total{client,method,uri,status}`다. `client`는 요청 로그의 `client`와 같은 규칙으로 줄인 값(정해진 꼴만, 그 밖은 `other`, 없으면 `none`)이다. 다만 API 프로세스마다 처음 본 값을 상한(`HttpRequestMetrics.CLIENT_LIMIT`)까지만 제 이름으로 세고, 그 뒤의 새 값은 `other`로 센다. 재시작 전까지 `other`에 실제 새 버전이 섞일 수 있으므로 정확한 버전은 요청 로그의 `client` 칸에서 본다. `uri`·`status`는 `http_server_requests`와 같다. 426(업데이트)으로 막힌 요청도 부른 경로로 센다. 어떤 버전이 어떤 경로를 아직 부르는지 볼 때 쓴다(SOMA-1140).
요청량·5xx 건수/비율·일반 지연의 요청 수 조건은 `acttub_http_requests_total`을 사용한다. API가 `status_class`·`latency_class`의 모든 조합을 0으로 먼저 등록하므로(값은 `HttpRequestMetrics`, 규칙은 [CONTRACT §6-4](../../apps/api/CONTRACT.md#6-4-관리용-모니터링-경로)), 새 라우트/상태의 첫 오류도 다음 수집에서 증가량으로 관측한다. 평균·p95·라우트별 상세는 기존 `http_server_requests_seconds_*`를 사용한다.

- 공개 health 실패: Cloud SM 표본과 공개 URL을 확인한다. DB 연결은 별도 점검한다.
- API 5xx(`api-errors`): 건수와 비율 경계를 함께 보고 Sentry에서 같은 환경·기간을 조사한다.
- 일반 p95(`api-latency`): 최소 요청 수 조건을 넘었는지 먼저 확인한다.
- 데이터 소스: `vector(0)` 정상 조회가 가능한지, PDC 연결·Prometheus가 살아 있는지 확인한다. 전용 규칙의 Error/No Data는 지속 시간이 지나면 경고한다.
- 필수 수집: 대상별 `up`의 `environment` label은 [지표 계약](../../deploy/monitoring/README.md#지표-계약)을 따른다. exporter의 실제 내용은 환경별 custom 지표로 구분한다.

수집 실패·대상 누락·표본 갱신 중단은 `collect-*` 규칙이 본다. 표본이 끊기면 Prometheus 조회 범위(5분)가 지난 뒤 없음으로 바뀌어 2분 지속 뒤 울린다. 일정 시간 넘은 낡은 값은 서비스 조건 평가에서 제외한다. 개별 서비스는 Error/No Data에서 직전 상태를 유지한다([데이터 없음·오류 처리](https://grafana.com/docs/grafana/latest/alerting/fundamentals/alert-rule-evaluation/nodata-and-error-states/)). 정상 표본이 돌아오기 전에 복구로 해석하지 않는다.
정상 수집 중 요청량 0은 무사용이다. p95의 `표본 없음`은 완료 표본이 없다는 뜻이다. 수집 상태가 실패·수집 전이거나 조회 자체가 Error이면 빈 화면을 정상으로 읽지 않는다.
외부 실패가 조건 건수 아래로 줄어도 최신 점검이 실패이면 쿼리는 No Data를 반환한다. 수집 공백 전의 성공을 복구 근거로 쓰지 않으며, 최신의 신선한 성공 표본이 있어야 실패 조건 해소를 반환한다. 일반 API 지연은 확인된 요청 수가 최소 조건보다 적으면 조건을 해소하지만, 그 이상인데 histogram이 없거나 계산할 수 없으면 No Data를 반환한다. 별도 histogram 누락 규칙은 `+Inf` 버킷까지 확인한다. 이 규칙은 API 프로세스가 뜬 지 5분 안에는 울리지 않는다. 새 프로세스는 첫 일반 요청이 끝나기 전까지 histogram 이 없고, 요청 수의 5분 증가량에는 옛 프로세스의 요청이 남기 때문이다(배포·재시작마다 울리던 오탐, SOMA-1096).
필수 API 지표 규칙은 HTTP 카운터의 모든 조합과 코치 진행 중 경로(`/v2/coach/start`·`reply`와 각각의 `/stream`)의 active count/sum/max를 확인한다. 이 경로 목록은 `HttpMonitoringConfiguration.ACTIVE_POST_ROUTES`와 같아야 한다. 수집 중인 다른 경로나 상태의 지표가 누락을 가리지 않으며 유휴 상태의 0은 정상적인 지표 존재로 취급한다.

## operations

`kind` 값은 `ExternalOperationMetrics`가 정한다.
이 화면의 External Operation 지표는 모두 `external_operations` 표를 주기적으로 집계한 gauge다. 현재 상태별 행 수(`current`), 시간 없는 행 수(`unmeasured`), 최장 시간, 집계 성공·시각이 있다.

최초 대기·재시도 대기의 최장 시간, running 행의 나이, 최초 접수 후 미완료 경과를 구분한다. 시간 없는 이전 행은 `unmeasured`에 표시한다. 이 값이 있으면 시간 gauge의 0을 정상 완료로 읽지 않는다.
원장 상태의 내부 집계 간격(`EXTERNAL_OPERATION_SNAPSHOT_MS`)과 Prometheus 수집 간격([수집 구성](../../deploy/monitoring/README.md#구성))이 따로 있다. 규칙 기준은 내부 갱신·수집·규칙 평가·통지 대기가 쌓이는 시간을 고려한 값이며, 실제 Cloud/Slack의 전송 지연은 아래 인수 검증에서 측정한다.
필수 External Operation 지표 규칙(`operation-metric`)은 종류별 대기/실행 상태와 미측정 상태, 최장 시간, 집계 성공/시각의 조합을 확인한다.
최장 대기는 `dashboards/operations.json`의 임계값부터 화면에서 주의 표시하고, `analysis-wait`(최장 대기)·`analysis-age`(최초 접수 후 미완료)가 Slack 조건이다. 코치는 `acttub_http_active_seconds_max`가 `http-inflight` 기준을 넘는 **진행 중 서버 HTTP 요청**을 본다. 브라우저가 요청을 취소해도 서버 처리는 계속될 수 있고, 프로세스가 끝난 뒤 남은 running 행은 원장 상태·Lease 지표로 본다. count/sum/max는 현재 진행 중 값이므로 `rate()`를 적용하지 않는다. inflight 경로 label은 `route`, 완료 HTTP 경로 label은 `uri`다.

접수·시도·외부 호출·재큐·종료 사건 카운터와 시간 histogram, 최종 실패 경고 두 개(`terminal`·`unclassified`)는 옛 큐 워커와 함께 지웠다(SOMA-1140). 새 원장 `ai_jobs`에는 아직 이를 대신할 경고가 없다.
원장 상태/Lease와 Sentry·Langfuse의 같은 환경·기간을 대조하며 재시도·Lease 상태를 모니터링 화면에서 변경하지 않는다. 설정 가능한 조사 링크에는 토큰·사용자 ID·세션·프롬프트·원문을 넣지 않는다.

## infrastructure

호스트 CPU·메모리·디스크는 공유 값 한 번만 집계한다. 디스크 `mountpoint`는 실제 데이터가 저장되는 호스트 경로와 대조한다.
CPU·가용 메모리·디스크 여유는 `cpu`·`memory`·`disk` 규칙이, 디스크가 거의 찼을 때는 `disk-critical`이 지속 시간 없이 경고한다. JVM·GC·Hikari 연결 풀은 환경별로 본다.
디스크 쓰기 한 건당 시간과 대기열은 장치별로 본다. 부하 시험 중 DB COMMIT이 멈추면 WAL fsync가 디스크 쓰기에 묶였는지 이 패널과 Hikari 대기 연결을 같은 시간대로 맞춰 본다. 알림 규칙은 없다.
CPU 패키지 온도는 `cpu-temperature`, SSD Composite 온도는 `ssd-temperature`가 경고한다. 코어별 온도와 NVMe 개별 센서는 화면에서만 본다. 두 온도 지표가 없어지면 `host-metric`이 누락으로 경고한다.
SSD SMART는 수명 사용률(`ssd-wear`), 장치가 정한 임계값 아래로 내려간 예비 공간(`ssd-spare`), 최근 1시간 안에 늘어난 미디어 오류(`ssd-media-errors`)가 경고다. 오류 기록 수는 지원하지 않는 명령도 쌓이므로 화면에서만 본다. 비정상 종료 횟수는 exporter가 내보내지 않아 전원 켜짐 횟수로 대신 본다([수집 구성 「지표 계약」](../../deploy/monitoring/README.md#지표-계약)). SMART를 읽지 못하면 `collect-smartctl`이 경고한다.
DB는 인증된 내부 probe 실패가 지속될 때 경고한다(`db`). 공개 health만 정상이라고 DB 정상으로 판단하지 않는다([CONTRACT §6-4](../../apps/api/CONTRACT.md#6-4-관리용-모니터링-경로)).
백업은 마지막 성공 뒤 경과(`backup-age`, 기준은 [DEPLOY-HOME §5](DEPLOY-HOME.md#5-자동-백업과-복원-검증)) 또는 미해결 실패 지속(`backup-failure`)이 경고다. 상태 읽기 실패·누락·파손·목적지 불일치는 별도 경고로 보고 마지막 성공 값으로 숨기지 않는다. exporter 단절 때 백업 복구를 보내지 않는다.
백업 복구 여부는 상태 파일뿐 아니라 기존 [복원 검증 절차](DEPLOY-HOME.md#5-자동-백업과-복원-검증)로 확인한다. 알림을 끄려고 성공 시각을 수동 갱신하지 않는다.

Grafana 토큰 두 개는 2027-02-21에 만료된다. 서비스 계정 `acttub-setup`의 `apply-py-2026-11-23`(`apply.py` 적용)과 access policy `acttub-alloy-logs-write`의 `acttub-alloy-2026-11-23b`(Alloy 로그 전송)다. 만료 14일 전인 2027-02-07 00:00 UTC부터 `grafana-token` 알림이 울린다. 새 토큰은 [처음 한 번 사람이 준비하는 것](#처음-한-번-사람이-준비하는-것) 3번과 7번 절차로 90일 기한을 두고 발급해 같은 자리(`~/.config/acttub/grafana-token`, 홈서버 `secrets/loki-token`)에 넣는다. 그 뒤 `rules.json`의 `grafana-token` 규칙에 박힌 시각(epoch 초)을 새 만료일 14일 전으로 고치고 `apply.py`로 적용한다. 고치지 않으면 알림이 계속 울린다.

## logs

앱 로그는 홈서버 Alloy가 Cloud Loki로 보낸다([ADR-038](../ADR.md#adr-038-앱-로그는-서버-밖-grafana-cloud-loki에-저장한다)). Alloy는 Docker 소켓 대신 읽기 호출만 통과시키는 `socket-proxy`로 컨테이너 로그를 읽는다([ADR-039](../ADR.md#adr-039-docker-소켓은-읽기-호출만-통과시키는-프록시-하나만-쥐고-alloy는-그-프록시로만-읽는다)). 지표와 달리 Cloud에 저장되며 Free 플랜 기준 한 달 50GB, 14일 보관이다([가격표](https://grafana.com/pricing/)). 대상·label·가림 규칙은 [수집 구성 「로그 전송」](../../deploy/monitoring/README.md#로그-전송)이 정한다.

호스트의 커널·Docker 데몬 줄은 `{environment="shared", service="kernel"}`·`{environment="shared", service="docker.service"}`로 본다.

Explore에서 stack의 Loki 데이터 소스를 고르고 `{environment="prod", service="api"}`처럼 `environment`·`service`로 고른 뒤 줄 안의 값(요청 ID·사용자 ID)은 `|=` 또는 `| json`으로 찾는다. 사용량은 Cloud Portal의 Usage에서 본다. 한 달 예상치가 50GB에 가까우면 수집 설정에서 dev를 뺀다. `apply.py`는 로그 데이터 소스·로그 화면·로그 규칙을 만들지 않는다.

## 종료 시각 있는 일시 중지

Slack 메시지의 일시 중지 링크는 Grafana의 공식 `.SilenceURL`을 사용한다. [공식 silence 화면](https://grafana.com/docs/grafana/latest/alerting/configure-notifications/create-silence/)에서 Alertmanager를 **Grafana**로 두고 시작·종료 날짜/시각을 지정한다.
`owner=acttub-monitoring` 및 대상 `environment`·`site`·필요한 `target`을 확인하고, 점검 이유를 기록한 뒤 적용한다. 전체 공유 PDC 점검은 dev/prod와 shared에 영향을 주므로 미리 범위와 시간을 정한다.
종료 시각 없는 규칙 Pause나 반복 mute interval로 계획 점검을 대신하지 않는다. Silence는 평가·대시보드를 계속 유지하고 통지만 중지하며, 종료 후 조건이 남으면 다시 통지해야 한다. 실제 작은 dev 점검에서 종료 전 억제와 종료 후 재통지를 확인한다.

## 실제 stack 인수 검증 기록

아래 항목은 **실제 계정/서비스에서 확인한 뒤** 시각·증거 링크·성공/실패를 별도 기록한다. 이 문서의 존재나 로컬 HTTP fixture 성공으로 체크하지 않는다.

| 확인 | 실제 성공 조건과 기록 |
|---|---|
| 계정/권한 | 세 개인 로그인, Admin 1/Viewer 2. Viewer 두 명이 세 화면·알림을 조회하고 데이터 소스/규칙/통지 설정을 바꾸지 못함. Portal 상속까지 확인 |
| 비용/보관 | 실제 Free 플랜·활성 사용자 3명·해당 월 SM 누적 사용량, 선택한 환경의 계획량과 남은 여유, Cloud·로컬 보관 기간 구분. 추가 위치/주소 없음 |
| PDC | network ID 일치, 연결 agent 확인, Cloud에서 local `up` 조회 성공. PDC가 prometheus:9090 외 DB/다른 호스트에 연결할 수 없음 |
| 외부 health | 선택한 환경의 공개 health 정상 200+본문, 제어된 dev/격리 대상의 500·200+비정상본문·timeout·복구. 실제 외부 위치 한 개 |
| 통지 배선 | prod·shared 알림은 #운영-장애, dev 알림은 #개발-점검에 최초 알림이 도착하고 환경/대상/조건/관측값/시각/대시보드/절차 링크가 올바름. webhook 채널을 실제 수신으로 확인 |
| 시간 | 공개 연속 실패 시작~Slack 최초 수신 ≤5분. 다른 규칙은 조건/지속 시간 충족 후 ≤2분. 실제 수신 시각을 기록 |
| 반복/해제 | 동일 장애 첫 통지 후 `repeat_interval`마다 재알림, 정상 관측 뒤 해제, 해제 뒤 재발은 새 최초 통지. 실패 사건 해제를 실행 성공으로 표시하지 않음 |
| 데이터 단절 | 격리 환경 PDC/Prometheus Error/NoData 경고. 개별 서비스 직전 상태 유지, 거짓 복구 없음. 필수 대상/지표/집계 갱신을 각각 끊고 정상 관측 재개로 복구 |
| 경계값 | HTTP 저트래픽/무표본, Expected Rejection, 새 실패 1건/미분류, 분석 대기·경과, inflight, 호스트·DB·백업의 `rules.json` 경계. 운영 데이터를 인위 변경하지 않음 |
| Silence | 종료 날짜/시각·일치 labels·영향받는 규칙을 확인. 기간 내 미전송, 종료 후 조건이 남으면 재통지 |
| 재적용/복구 | 실제 `diff` 검토, `apply` 뒤 `diff`가 변경 없음, 기존 타인 설정 보존, `.backups/`와 직전 커밋으로 복구 가능 |
| 호스트 지표 | 실제 홈서버에서 node의 CPU·`MemAvailable`·데이터 filesystem·디스크 쓰기 값을 `/proc/stat`·`/proc/meminfo`·`df`·`/proc/diskstats`와 대조. 온도는 `/sys/class/hwmon/*/temp*_input`, SMART는 호스트 `smartctl -a /dev/nvme0`과 대조. 30일 예상 저장량과 여유 공간 확인 |
