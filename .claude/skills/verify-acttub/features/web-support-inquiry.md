# 웹 문의하기 (app.support-inquiry)

방문자가 로그인 없이 웹 고객센터에서 유형·회신 이메일·내용을 적어 문의를 보내고, 접수 화면에서 적은 이메일을 다시 확인한다. 운영자는 운영 경로로 그 문의를 읽는다. 스펙: [app.support-inquiry](../../../../docs/specs/app/support-inquiry.md).

## Sub-features

- `inquiry-open`: 「문의하기」 양식이 열리고, 빈 양식에서는 「문의 보내기」가 꺼져 있다.
- `inquiry-submit`: 유형·이메일·내용(10자 이상)을 채우면 버튼이 켜지고, 보내면 「문의를 받았어요」와 적은 이메일이 보인다.
- `inquiry-stored`: 접수한 문의가 `status=open`, `user_id` 없음, `client=web/<버전>`으로 저장된다.
- `inquiry-admin-read`: 운영 경로 조회(`status=open`)에 새것부터 나온다.

## How to get to it (user POV)

- 랜딩 위 메뉴 「고객센터」 → 「문의하기」 카드(`/help` → `/help/contact`). 흐름 파일이 이 입구를 쓴다.
- 고객센터 아래쪽의 「문의하기」 링크와 버튼(같은 `/help/contact`).
- 사이트 아래 메뉴(푸터)의 「문의하기」, 사업자 정보 줄의 「문의하기」.
- 웹 내 계정의 「새 문의하기」. 웹 로그인이 필요해서 이 스택에서는 닿지 않는다(Gotchas).

## Driving it with verify.sh

Preconditions:

- `$V doctor`가 모두 `ok`다.
- 같은 IP로 최근 10분에 문의를 5건 넘게 보내지 않았다(한도 429).

- **양식까지 간다.** 랜딩에서 「고객센터」, 이어서 「문의하기」를 누른다. `$V web-run web-support-inquiry.js`를 돌린다. `web/web-support-inquiry/01-help.jpg`, `02-contact-empty.jpg`가 생기고, `run.log`에 `CHECK ok 빈 양식에서는 「문의 보내기」가 꺼져 있다`가 찍힌다.
- **채우고 보낸다.** 같은 흐름이 「유형」에서 `오류 신고`를 고르고, 「회신 이메일」에 `verify-inquiry@example.com`을 넣고, 「내용」을 채운다. `03-contact-filled.jpg`가 생기고 `CHECK ok 채우면 「문의 보내기」가 켜진다`가 찍힌다. 보낸 뒤 `role=status` 안에 「문의를 받았어요」가 나오고, `04-contact-done.jpg`·`04-contact-done.aria.txt`에 이메일이 보인다. 마지막 줄은 `DONE ok`다.
- **저장을 확인한다.** `$V sql "select category, email, client, status, user_id from support_inquiries order by created_at desc limit 1" --save support-inquiry`를 돌린다. `bug | verify-inquiry@example.com | web/0.1.0 | open |`(user_id 빈칸)이 나와야 한다.
- **운영자가 읽는다.** `$V api GET "/v2/admin/support/inquiries?status=open" --token verify-admin-token --save admin-inquiries-open`을 돌린다. `HTTP 200`이고, 첫 건이 같은 이메일·본문이어야 한다.

## Gotchas

- 「고객센터」 화면의 큰 제목은 heading 역할이 아니다. 화면 도착은 「무엇을 도와드릴까요?」 글자로 기다린다(`waitText`).
- 링크 이동은 Next 클라이언트 이동이라 `waitForURL`이 끝나지 않는다. `waitPath('/help/contact')`를 쓴다.
- 개발 서버 화면 왼쪽 아래의 「N Issue」 표시는 Next 개발 오버레이다. 원인은 `run.log`의 `CONSOLE error` 줄에서 본다. 2026-12-13에는 랜딩의 `<script>` 렌더 경고 하나였다.
- 회원 문의(`user_id`가 남는 경우)와 「내 문의」 목록은 웹 로그인이 필요하다. 웹 로그인은 구글·애플·카카오·네이버뿐이라 이 스택에서 사용자 경로로는 닿지 않는다. 증명했다고 보고하지 않는다.
- 문의 접수 한도는 API 프로세스 안에서 센다. `down`·`up`을 하면 초기화된다.
