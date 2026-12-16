---
name: drive-app
description: Acttub 웹(apps/web)과 iOS 앱(apps/mobile)을 로컬 스택에 띄워 사용자처럼 실제로 누르고 입력해, 스크린샷·DB 행·API 응답으로 동작을 증명한다. 테스트·빌드 검사(/verify)가 아니라 실제 화면 조작이다. 화면이나 API 변경이 실제 앱에서 되는지 볼 때, 기능 지도(features/)의 흐름을 돌릴 때 쓴다.
---

# drive-app

로컬에 API·웹·앱을 이 실행 전용으로 띄우고, 웹은 Aside 에이전트 탭에서, 앱은 iOS 시뮬레이터에서 AXe로 조작한다.
모든 명령은 `scripts/drive.sh` 하나를 거친다. 이 스크립트는 자기가 띄운 프로세스·DB·앱만 끄고 지우며, 증거 폴더는 남긴다.

```sh
V=.claude/skills/drive-app/scripts/drive.sh   # 저장소 루트에서
```

## 범위

- 증명은 로컬 스택에서만 한다. 실행마다 로컬 Postgres에 새 DB(`acttub_drive_<시각>`)를 만들고, `down` 때 지운다.
- 테스트 계정은 저장소에 있는 개발용 로그인이다(`provider: development`, [login 스펙](../../../docs/specs/account/login.md)). `up`이 서버에 `DEVELOPMENT_AUTH_PROVIDER=1`을 넣는다. id는 아무 문자열이나 쓴다.
- dev 서버(`dev.acttub.com`)는 읽기만 한다. 운영은 조작하지 않는다.
- 웹 브라우저는 Aside(`aside` CLI)만 쓴다. 시뮬레이터 조작은 AXe(`axe`)만 쓴다.

## Launch

1. `$V up`을 실행한다. 순서: API jar를 굽는다 → 전용 DB를 만든다 → API를 띄운다(Flyway가 빈 DB를 끝까지 올린다) → 개발용 로그인을 확인한다 → `next dev`를 띄운다. 첫 실행은 2~4분 걸린다. 마지막 줄에 `준비됨. 웹 http://127.0.0.1:<포트> API http://127.0.0.1:<포트> DB <이름>`이 나오면 준비가 끝난 것이다. 이 줄은 프록시를 거친 `/health`가 이 실행의 표식을 돌려준 뒤에만 나온다. 중간에 실패하면 띄운 것을 스스로 정리한다.
2. 모바일이 필요하면 `$V mobile-build`를 실행한다. iOS 시뮬레이터용 Debug development build를 만들고 번들 id를 워크트리마다 다른 `com.acttub.app.drive.<워크트리 해시 6자>`로 바꾼다(이름은 `Acttub drive <해시>`). 처음엔 20~30분 걸리고, 다시 빌드하면 3분쯤 걸린다. 네이티브(`app.json`·플러그인·`package.json`)가 바뀌지 않았으면 다시 할 필요가 없다. JS는 Metro가 지금 트리에서 준다.
3. `$V mobile-up`을 실행한다. Metro를 `--clear`로 띄우고, 기본 기기(`iPhone 18 Pro`)에 조작용 앱을 깔아 켠다. 이어서 `$V wait-ui "Google로 계속하기" 180`이 `보임:`을 찍으면 쓸 수 있다.
   - 기본 기기를 다른 작업이 쓰고 있으면 꺼진 기기의 복제본을 쓴다: `DRIVE_SIM_NAME="<꺼진 기기 이름>" $V mobile-up --clone`. 켜진 기기는 복제되지 않는다. 복제본은 `down`이 지운다.
   - Metro가 이미 떠 있을 때 `mobile-up`은 다시 빌드한 앱만 갈아 끼운다. 기기를 바꾸려면 `$V mobile-down` 뒤 다시 `mobile-up`을 실행한다. `mobile-down`은 API·웹·DB를 그대로 둔다.
   - 로그인 id는 `mobile-up`마다 새로 정한다(`drive-<시각>`, `.scratch/drive-app/state/login_id`). 그래서 첫 로그인, 곧 가입·동의부터 시작한다. 같은 계정으로 다시 들어가려면 `DRIVE_LOGIN_ID=<id>`를 준다.
   - 시뮬레이터는 앱을 지워도 키체인(로그인 토큰)을 남긴다. 같은 `up` 안에서 `mobile-down` 뒤 다시 `mobile-up`하면 지난 로그인이 이어져 온보딩이나 홈부터 열린다. 로그인 화면부터 다시 하려면 `down`·`up` 뒤 `mobile-up`을 한다. 새 DB에서는 지난 토큰이 통하지 않는다.

## Doctor

`$V doctor`는 읽기만 하는 점검이다. 무언가 이상하면 다른 명령보다 먼저 돌린다. 모든 줄이 `ok`면 rc가 0이다.
보는 것:
- HEAD가 `up` 때와 같은가.
- API·웹·Metro 포트를 이 실행의 프로세스가 듣는가.
- `/health`가 이 실행의 7자 표식을 돌려주는가.
- 마이그레이션 실패가 없는가.
- 시뮬레이터가 켜져 있고 조작용 앱이 깔려 있는가.
- Device Hub 창이 닫혀 있는가.
- Metro가 개발용 로그인 비계(scaffold)를 읽었는가.

`FAIL` 줄이 있으면 그 실행은 조작하지 말고 `$V down` 뒤 `$V up`부터 다시 한다.

## Drive

기능마다 조작법은 [features/README.md](features/README.md)의 지도에 있다. 증명하려는 기능 파일을 먼저 열고, 그 파일의 순서대로 돌린다.

- **웹:** `$V web-run <journeys/의 파일>`을 실행한다. 흐름 파일은 Playwright 모양 JS다. `scripts/web-prelude.js`가 앞에 붙어 탭(`page`)을 열고 그 origin의 저장소를 비운다. 흐름 안에서는 다음 함수를 쓴다.
  - `step(글)`, `check(조건, 글)`
  - `shot(이름)`: 전체 화면 그림
  - `aria(이름)`: 보이는 글
  - `waitPath(경로)`, `waitText(글)`

  선택자는 역할과 이름(`getByRole`·`getByLabel`)으로 쓴다. 한 흐름은 120초 안에 끝나야 한다. 실패하면 그 순간의 `failure.jpg`·`failure.aria.txt`와 브라우저 콘솔 오류가 남는다.
- **모바일:** `$V axe tap --label "<접근성 이름>" --wait-timeout 10`, `$V axe type "<글>"`, `$V wait-ui "<글자>" [초]`를 쓴다. 이름은 `axe describe-ui`의 `AXLabel`에서 고른다. 좌표는 쓰지 않는다. `drive.sh axe`는 누르기 전에 앞에 있는 앱이 이 워크트리의 `Acttub drive <해시>`인지 확인하고, 아니면 멈춘다.
- **API·DB:**
  - `$V api <METHOD> <경로> [json] [--token T] [--save 이름]`: 앱 헤더 `X-Acttub-Client`·`X-Acttub-Contract`를 붙인다. 운영 경로 토큰은 `drive-admin-token`이다.
  - `$V dev-login <id>`: 개발용 로그인 응답을 받는다.
  - `$V sql "<select>" [--save 이름]`: 읽기 전용 트랜잭션으로 조회한다.

## Evidence

증거는 `.scratch/drive-app/evidence/<실행>/`에 남는다. 경로는 `$V evidence`로 본다. `DRIVE_EVIDENCE_ROOT`로 위치를 바꿀 수 있다. 하위 폴더:
- `web/<흐름>/`: `run.log`(STEP·CHECK·CONSOLE), 단계별 `.jpg`, `.aria.txt`
- `mobile/`: `<이름>.png`와 같은 순간의 접근성 트리 `<이름>.ui.json`
- `api/`, `db/`: `--save` 결과
- `actions.log`: 이 실행에서 부른 명령의 시각별 기록
- `logs/`: API·웹·Metro 로그. `down`이 옮겨 둔다.

증명 기준:
- 사용자 경로로 조작한다. 화면의 버튼·링크·양식을 쓰고, 상태를 바꾸는 내부 경로나 테스트 전용 입구는 쓰지 않는다. 화면 밖의 사전 준비(예: 운영 경로로 블로그 글 게시)는 기능 파일이 정한 것만 쓴다.
- 행동 전과 후를 모두 남긴다. 마지막 화면 하나로는 증명이 되지 않는다.
- 부수 효과를 화면과 따로 확인한다. 저장된 행은 `sql --save`로, 다른 사용자 경로에서 보이는 결과는 `api --save`로 남긴다.
- 가짜는 운영에서도 경계 밖인 것에만 쓴다. AI 키, 파일 저장소, 소셜 로그인 SDK가 여기에 든다(아래 「한계」).
- 지도에 입구가 여럿이면, 돌린 입구와 돌리지 않은 입구를 보고에 나눠 적는다.

## Cleanup

- `$V mobile-down`은 모바일만 내린다. Metro를 끄고, 조작용 앱을 지우고, 복제 기기면 기기째 지우고, 비계를 걷는다.
- `$V down`은 이 실행이 띄운 웹·Metro·API 프로세스 트리를 끈다. 이어서 조작용 앱을 지우고, 복제 기기를 지우고, 비계를 지우고, 전용 DB를 지운다. 증거는 지우지 않는다. 마지막에 남은 증거 파일 목록을 찍는다. 프로세스 이름으로 찾아 끄지 않는다.
- `$V mobile-clean`은 `mobile-build`가 만든 `apps/mobile/ios/`(만들 때 남긴 표식이 있을 때만), 가짜 `GoogleService-Info.plist`, 빌드 로그를 지운다. 다음 모바일 조작까지 시간이 길면 돌린다.
- 끝나면 `apps/mobile/.drive-scaffold/`(비계)가 없어야 한다. 이 폴더는 `.gitignore`·`.easignore`에 있어 `git status`에 보이지 않으므로 `ls`로 본다.

## Helpers

모두 `scripts/`에 있고 실행 권한이 있다.

- `drive.sh`: 하네스 본체. 인자 없이 부르면 명령 목록을 찍는다.
- `web-prelude.js`: `web-run`이 흐름 앞에 붙이는 머리말이다. 위 「Drive」의 함수를 정의한다.
- `web-evidence.py`: Aside 출력의 `SHOT`·`ARIA` 줄을 그림·글 파일로 풀고, 나머지 줄은 `run.log`에 남긴다. `web-run`이 부른다.
- `../scaffold/`: 개발용 로그인 비계 원본. `mobile-up`이 `apps/mobile/.drive-scaffold/`에 복사하고, `down`이 지운다.
- `../journeys/`: 웹 흐름 파일. 기능 파일이 가리킨다.

## 한계와 함정

- AI 키는 가짜다. 코칭·리딩 채점·대본 나누기 같은 AI 호출은 실패한다. 파일 저장소도 붙이지 않아서 녹음·영상 올리기는 503이다. 이런 흐름은 지도에 「이 스택에서 막힘」으로 적는다.
- 시뮬레이터에서 소셜 로그인은 막힌다. 구글은 비밀번호 입력에서, 애플·카카오·네이버는 계정이 필요해서 막힌다. 그래서 `mobile-up`이 비계를 깐다. 비계의 Metro 설정이 `lib/provider-sdk`를 바꿔 「Google로 계속하기」만 개발용 로그인으로 보낸다. 그 뒤의 가입·동의·토큰 흐름은 진짜 앱 코드다. 비계를 빼려면 `DRIVE_DEV_LOGIN=0`을 준다.
  - 비계 설정은 `mobile-up`이 띄운 Metro만 읽는다. 그 Metro에만 `EXPO_OVERRIDE_METRO_CONFIG`로 경로를 주고, Metro 로그에 비계 줄이 없으면 멈춘다. 그래서 비계가 남아도 `expo start`·`eas build`·Release 빌드는 진짜 구글 로그인을 쓴다.
  - 저장소에 `apps/mobile/metro.config.js`가 생기면 비계 설정이 그것을 불러 감싼다. 다른 확장자(`metro.config.ts` 등)로 생기면 비계를 고쳐야 한다.
- 조작용 앱에는 주소 종류(URL scheme)가 없다. 딥링크·공유 링크로 여는 흐름은 이 앱으로 증명할 수 없다.
- Aside 탭이 지원하지 않는 것과 대신 쓰는 방법:
  - `page.on('console')` → `page.console.logs()`(머리말이 끝에 읽는다)
  - `ariaSnapshot` → 머리말의 `aria()`가 innerText로 대신한다
  - `waitForURL`은 Next 클라이언트 이동을 기다리지 못한다 → `waitPath()`
- 에이전트 탭은 사용자 Aside 프로필을 쓴다. 저장소 값은 `http://127.0.0.1:<포트>` origin에만 쌓이고, 머리말이 흐름을 시작할 때 비운다. `DRIVE_ASIDE_INCOGNITO=1`은 그 프로필에 시크릿 창이 열려 있을 때만 붙는다.
- 처음 켠 개발 빌드는 개발 메뉴가 화면을 덮는다. `mobile-up`이 `EXDevMenu*` 설정으로 꺼 둔다. 그래도 보이면 `$V axe tap --label "닫기"`를 누른다.
- 가짜 `GoogleService-Info.plist`의 `API_KEY`는 `AIza`로 시작하는 39자여야 한다. 아니면 Firebase가 앱을 켜자마자 끈다(SIGABRT). `mobile-build`가 모양을 확인한다.

## 지도 유지

앱이 바뀌어 지도가 틀리면 그 기능 파일을 고친다. 바뀐 동작은 코드에서 확인하고, 고친 순서를 이 스택에서 다시 돌려 통과한 것만 적는다. 앱 동작이 실제로 깨졌으면 지도를 맞추지 말고 따로 알린다. 기능 파일은 [docs/specs](../../../docs/specs/README.md)의 기능 id와 [features/README.md](features/README.md) 「기능 파일 형식」을 따른다.

pstack 플러그인을 쓰면 `/pstack:maintain-verification-skill`이 이 점검을 기능마다 돌린다. 저장소 밖 개인 플러그인이라 없을 수 있다.
