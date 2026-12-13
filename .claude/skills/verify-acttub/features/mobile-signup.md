# 앱 첫 로그인·동의·온보딩 (account.login · account.consent · account.profile)

처음 온 사람이 앱 로그인 화면에서 로그인 버튼을 누르고, 필수 동의 둘에 동의해 계정을 만든 뒤, 온보딩 질문 일곱 개에 답하고 홈에 닿는다. 스펙: [account.login](../../../../docs/specs/account/login.md), [account.consent](../../../../docs/specs/account/consent.md), [account.profile](../../../../docs/specs/account/profile.md).

## Sub-features

- `login-first`: 처음 보는 신원으로 로그인하면 동의 화면이 나온다. 이때 계정 행은 아직 없다.
- `consent-required`: 필수 둘(「만 14세 이상 · 이용약관」, 「개인정보 처리 · AI 분석」)에 동의해야 「동의하고 시작하기」로 계정이 생긴다. 선택 문서는 `declined`로 남는다.
- `onboarding`: 닉네임 → 생년월일 → 성별 → 연기 이유 → 경력 → 하고 싶은 연기 → 알게 된 곳, 일곱 문항이 프로필에 저장된다.
- `home-first`: 온보딩이 끝나면 홈 탭에 「뭐부터 해 볼까요?」 안내가 나온다.
- `consent-leave`: 동의 화면에서 「동의하지 않고 나가기」를 누르면 계정 행이 생기지 않는다. 아직 돌리지 않았다.
- `login-again`: 같은 신원으로 다시 로그인하면 계정이 늘지 않는다. `VERIFY_LOGIN_ID=<id>`로 다시 띄워 돌린다. 아직 돌리지 않았다.

## How to get to it (user POV)

- 앱을 처음 켜서 로그인 화면의 「Google로 계속하기」를 누른다. 이 스택에서는 비계가 이 버튼을 개발용 로그인으로 보낸다. 흐름이 이 입구를 쓴다.
- 「Apple로 로그인」, 카카오, 네이버. 시뮬레이터에서는 계정 입력에서 막혀 증명하지 못한다(Gotchas).
- 게스트로 쓰다가 가입하는 경로([account.guest](../../../../docs/specs/account/guest.md)). 아직 지도에 없다.

## Driving it with verify.sh

Preconditions:

- `$V up`, `$V mobile-build`가 끝났다.
- `$V mobile-up`(또는 `--clone`) 뒤 `$V wait-ui "Google로 계속하기" 240`이 `보임:`을 찍었다.
- `$V doctor`가 모두 `ok`다. `id=$(cat .scratch/verify/state/login_id)`로 이번 로그인 id를 잡아 둔다.

- **로그인.** `$V shot 01-login`, `$V axe tap --label "Google로 계속하기" --wait-timeout 10`, `$V wait-ui "동의하고 시작하기" 30`, `$V shot 02-consent`를 차례로 돌린다. 동의 화면에 필수 2개·선택 3개가 보인다.
- **아직 행이 없다.** `$V sql "select count(*) from user_identities where provider = 'development' and provider_uid = '$id'" --save identities-at-consent`가 `0`이어야 한다.
- **필수 동의.** `$V axe tap --label "필수 만 14세 이상 · 이용약관"`, `$V axe tap --label "필수 개인정보 처리 · AI 분석"`, `$V shot 03-consent-checked`, `$V axe tap --label "동의하고 시작하기"`, `$V wait-ui "반가워요, 배우님!" 30`을 돌린다. 「짧은 질문 7개」 안내가 나온다.
- **계정과 동의 기록.** 같은 조회를 `--save identities-after-consent`로 다시 돌리면 `1`이다. 동의 기록은 `$V sql "select d.type, d.required, c.action from user_consents c join consent_documents d on d.id = c.document_id join user_identities i on i.user_id = c.user_id where i.provider_uid = '$id' order by 2 desc, 1" --save consents-after-signup`으로 남긴다. 필수 셋(`terms`·`privacy`·`ai_analysis`)이 `granted`, 선택이 `declined`여야 한다. 화면의 「개인정보 처리 · AI 분석」 한 줄이 두 문서에 함께 동의한다.
- **온보딩.** 질마다 진행 표시(`1 / 7`…`7 / 7`)를 `wait-ui`로 기다린 뒤 누른다.
  1. 「시작하기」를 누르고 닉네임 칸에 `$V axe type "verify"`를 친다. 이어서 키보드의 다음 키 `$V axe tap --id "Next:"`를 누른다.
  2. 생년월일은 기본값 2006-01-01 그대로 두고 「다음」을 누른다.
  3. 「선택 안 함」을 누른다.
  4. 「취미」를 누른다.
  5. 「1년 미만」을 누른다.
  6. 「매체 (TV·영화)」를 누른 뒤 「다음」을 누른다.
  7. 「친구·지인」을 누른 뒤 「완료」를 누른다.

  하나만 고르는 질문(3~5)은 누르면 바로 넘어간다. 단계마다 `$V shot`을 남긴다.
- **홈과 프로필.** 「verify님, 반가워요!」와 「뭐부터 해 볼까요?」, 아래 탭 막대(연습·챌린지·커뮤니티·프로필)가 보인다. `$V shot 10-home`을 남긴다. 이어서 `$V sql "select p.name, p.gender, p.birth_date, p.experience, p.goal, p.signup_client, (select string_agg(direction, ',') from user_profile_directions d where d.user_id = p.user_id) from user_profiles p join user_identities i on i.user_id = p.user_id where i.provider_uid = '$id'" --save profile-after-onboarding`을 돌린다. 결과가 `verify | unspecified | 2006-01-01 | under_1y | hobby | app/1.2.0 | media`여야 한다.

## Gotchas

- 기본 기기는 다른 작업도 쓴다. 그 작업의 `expo start`나 앱이 앞으로 나오면 `verify.sh axe`가 「앞에 있는 앱이 검증 앱이 아니다」로 멈춘다. 이때는 `$V mobile-down` 뒤 꺼진 기기 복제본(`VERIFY_SIM_NAME=... $V mobile-up --clone`)으로 옮긴다. 옮기면 새 로그인 id로 처음부터 다시 한다.
- 닉네임 화면에는 「다음」이 둘이다(화면 버튼과 키보드 키). `--label "다음"`은 「Multiple (2) accessibility elements matched」로 실패한다. 키보드 키 `--id "Next:"`를 쓴다.
- 새 기기(복제본 포함)는 키보드 위에 「Speed up your typing…」 안내와 「Continue」를 띄우고, 이 안내가 키보드 키를 가린다. 먼저 `$V axe tap --label "Continue"`를 누른다.
- `axe describe-ui` 원문은 `/`를 `\/`로 적는다. 화면 글자는 `wait-ui`(JSON을 풀어 찾는다)로 기다린다.
- 개발용 로그인 신원은 이메일을 주지 않는다. 그래서 `users.email`이 비어 있는 것이 정상이다.
- 소셜 로그인 SDK 화면(구글 계정 선택, 애플 암호, 카카오·네이버 로그인)은 비계가 건너뛴다. 「Google로 계속하기」 뒤의 서버 호출과 화면 전환만 진짜다. SDK 자체는 실기기에서 확인한다.
- 받아쓰기는 시뮬레이터에서 동작하지 않는다. 글은 `axe type`으로만 넣는다.
