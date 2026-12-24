# 커뮤니티

- 진행: 되살림 (SOMA-873). 앱 화면에 보이는 이름은 「게시판」이다.

[쓰는 법](../README.md)과 [공통 규칙](../common.md)을 먼저 읽는다.

2026-09-17 계정 요구사항 검토에서 커뮤니티(게시판)를 0.1.0에서 뺐고, SOMA-873에서 서버 API를 되살렸다.
내리기 전(git `80932a582^`의 `community/community`)에 있던 경로와 JSON 칸 이름은 차단 목록·차단 풀기·댓글 고치기 세 주소를 빼고
그대로 쓰고(아래 「규칙·제약」), 사진 주소와 그 칸은 되살린 뒤에 더했다. 앱에서는 커뮤니티 탭의 첫 큰 분류 「게시판」이다
(옆 분류 「오디션」·「입시」는 [app.audition](../app/audition.md#규칙제약)).

## 용어

| 용어 | 뜻 | 피할 말 |
|---|---|---|
| Community (커뮤니티) | 배우들이 글과 댓글을 주고받는 자리. 코드·문서·이슈에서는 이 이름을 쓰고, 앱 화면에는 "게시판"으로 보인다. | 포럼 |

## 규칙·제약

- 회원 전용이다. 읽기도 로그인이 필요하고 게이트(동의·프로필)를 지나야 한다. 게스트는 403 `member_only`.
- 쓸 수 있는 분류는 자유(`free`)·질문(`question`)·홍보(`promo`) 순서다(V88). 오디션 정보(`audition`) 글은 홍보로,
  상대역 구함(`partner`) 글은 자유로 옮겼고 두 분류는 꺼 두었다(is_active=false). 그 전 V86에서는 옛 입시 Q&A·정보공유
  행을 id 그대로 질문·오디션 정보로 이름만 바꿨다.
- 연습을 마친 화면(리딩 완료·챌린지 참여 완료)에서 「상대역 구하기」는 자유 칸, 「다른 배우한테 물어보기」는 질문 칸으로
  제목·본문을 미리 채운 글쓰기를 연다(SOMA-1054, 1.2.0). 챌린지 참여 완료에서는 「다른 배우한테 물어보기」 대신
  「이 대사 이야기」가 그 챌린지의 대사별 이야기를 연다. 서버 글쓰기 API는 그대로다. 상대역 글의 연락은 글쓴이 이름의
  1:1 메시지([community.messages](messages.md))로 한다.
- 글 제목은 선택이고 본문은 필수다(SOMA-1306). 글 쓰기·고치기에서 `title`을 빼거나 비우거나 공백만 보내면 제목 없는 글이 되고,
  응답의 `title`은 `null`이 아니라 빈 문자열이다. 고치기에서 `title`을 빼면 있던 제목도 지워진다(`image_ids`와 다르다).
- 대사별 이야기(SOMA-1308): 글은 공개 챌린지 하나에 묶을 수 있다. 글쓰기 요청의 `challenge_id`(선택)로 묶고, 글 응답의 `challenge`(`id`·`line`·`work`·`character`, 묶이지 않았거나 챌린지가 가려지거나 지워졌으면 null)로 원래 대사를 다시 보여 준다. 묶음은 문구가 아니라 챌린지 id 만으로 하므로 문구가 같은 다른 챌린지의 글은 섞이지 않는다. `GET /v2/community/posts?challenge_id=`는 그 챌린지에 묶인 글만 최신순으로 준다(챌린지가 공개 상태가 아니면 빈 목록). 없거나 가려졌거나 지워진 챌린지에 묶으려 하면 404 `challenge_not_found`. 앱은 이때 쓰던 제목·본문·사진을 두고 묶음만 풀어, 다시 올리면 일반 글로 올라간다고 알린다. 대사별 이야기 화면도 챌린지가 404 `challenge_not_found`면 다시 시도 없이 볼 수 없다고만 알린다. 묶음은 글을 쓸 때만 정하고 고칠 수 없다. 참여작 댓글(`entry_comments`)과는 별개이며, 영상을 공개하지 않아도 쓸 수 있다. 개인 대본·비공개 영상·연습자 명단은 응답에 담지 않는다. 차단·신고·삭제는 다른 글과 같다.
- 연습 파트너 모집 글(SOMA-1309)은 일반 글에 모집 정보(역할·시간대·연습 방식·모집 상태)를 붙인 글이고 규칙은
  [community.partner-recruit](partner-recruit.md)에 있다. 모집 글인지는 모집 정보 행의 유무로만 가르고 제목의 단어로 가르지 않는다.
- 작성자 이름(`author_name`)은 챌린지와 같은 공개 이름(`user_profiles.name`, 없으면 "배우")이다
  ([account.profile](../account/profile.md#규칙제약)). 별도 닉네임은 없다. 탈퇴하면 글·댓글 행은 남기고 작성자는
  [공통 규칙 「탈퇴·삭제」](../common.md#탈퇴삭제)대로 "탈퇴한 사용자"로 보인다. 탈퇴 화면 안내에 이 문장을 다시 넣는다.
- 새 글·댓글은 실명(anonymous=false)이 기본이다. 앱 글쓰기·댓글 입력에는 「익명으로 올리기」가 있고, 켜면 올리기 전에 다른 사람에게 보일 이름을 한 줄로 알린다(SOMA-1305). 익명 글은 "익명", 익명 댓글은 "글쓴이"(익명 글을 쓴 사람)·"익명N"(글 하나 안에서만 같은 번호, 다른 글과 이어지지 않는다)으로 보이고 작성자 id·이름·사진은 응답에 없다. 글을 고칠 때는 익명 여부를 바꾸지 않는다.
- 글의 제목·본문이나 댓글 본문에 연락처(휴대전화 번호, 카톡·인스타·텔레그램 아이디, 오픈채팅·인스타 링크)가 있으면 글 쓰기·고치기와
  댓글 쓰기가 422 `community_contact_info`로 거절된다. 판정은 보수적이다 — 평범한 문장이 막히지 않는 쪽을 택하고 전자우편은 보지 않는다.
- 차단은 사람 단위 `user_blocks`를 챌린지와 함께 쓴다(challenge.block, ADR-032). 어느 쪽이 걸었든 서로의 실명 글·댓글이
  보이지 않는다(지워졌거나 가려진 상위 댓글의 빈자리 행은 남는다. 아래 「빈자리 행」). 0.1.0 전의 `community_blocks`는 옮기지 않고 그대로 읽어 차단한 쪽에서만 가린다.
- 익명 글·댓글은 차단한 시각 뒤에 올라온 것만 서로 보이지 않고, 차단 시각까지 올라온 것은 그대로 보인다(SOMA-1305). 이미 있던 익명
  글까지 가리면 차단해 보고 사라지는 글로 누가 썼는지 알 수 있고, 하나도 가리지 않으면 차단당한 사람이 익명으로 계속 말을 걸 수 있기
  때문이다. 서로 차단했으면 이른 차단 시각이 기준이고, 차단을 풀면 다시 보인다.
- 차단으로 보이지 않는 글·댓글은 실명이든 익명이든 댓글 쓰기·좋아요·신고·고치기·지우기에서도 없는 글·댓글과 같은 404다. 답이 다르면 차단
  상대가 쓴 글임을 알 수 있기 때문이다.
- 게시판에서는 차단 걸기(`POST /v2/community/blocks`, `user_blocks`에 넣는다, 자기 자신은 400 `cannot_block_self`, 없는 사람은 404
  `user_not_found`)만 하고, 차단 목록 보기와 풀기는 챌린지와 같은
  `/v2/me/blocks`([challenge.block](../challenge/block.md))로 한다. 걸기는 챌린지와 같은 길로 넣되, 탈퇴한 사람도 차단된다(챌린지의
  걸기는 404다). 게시판의 차단 목록(`GET /v2/community/blocks`)·풀기
  (`DELETE /v2/community/blocks/{blocked_id}`)는 앱·웹이 부르지 않아 SOMA-1126에서 지웠다. `/v2/me/blocks`는 `user_blocks`만
  보여 주고 풀므로 0.1.0 전 `community_blocks` 행은 목록에 나오지 않고 풀 수도 없다.
- 없는 분류로 글을 쓰면 404 `category_not_found`, 남의 글을 고치거나 지우거나 남의 댓글을 지우면 403 `not_author`, 글·댓글 목록의
  커서가 틀리면 400 `invalid_cursor`다.
- 댓글은 고치지 않고 지운다(`DELETE /v2/community/comments/{comment_id}`). 댓글 고치기(`PATCH /v2/community/comments/{comment_id}`)는
  앱·웹이 부르지 않아 SOMA-1126에서 지웠다.
- 답글은 한 단계다(SOMA-1314, V120 `community_comments.parent_comment_id`). 댓글 쓰기(`POST /v2/community/posts/{post_id}/comments`)에
  `parent_comment_id`로 답하려는 댓글을 보내면 그 댓글 아래에 붙고, 답글을 가리켜 보내면 그 답글의 상위 댓글 아래에 붙는다.
  응답의 `parent_comment_id`는 늘 이렇게 정해진 상위 댓글이고 일반 댓글은 null이다. 상위 댓글이 지워졌거나 가려졌어도 그 아래
  남은 답글에는 답할 수 있다.
- 답하려는 댓글이 없거나, 다른 글의 것이거나, 지워졌거나, 가려졌거나, 차단으로 보이지 않으면 404 `comment_not_found`다. 가려진
  댓글은 그 작성자가 답해도 같다. 글쓴이와 차단해 글이 보이지 않으면 404 `post_not_found`다.
- 댓글 목록은 답글도 다른 댓글과 섞어 작성순으로 준다. 앱이 상위 댓글 아래로 묶어 한 단계 들여 보여 준다.
- 빈자리 행: 지워졌거나 신고로 가려진 상위 댓글에 답글(지워지거나 가려지지 않은 것)이 남아 있으면 목록에 자리만 남긴다.
  `placeholder: true`, `body`는 "삭제된 댓글입니다", 작성자(`author`·`author_name`)는 null, `status`는 visible이다. 원래 내용과
  작성자는 주지 않고, 가려진 것인지 지워진 것인지도 알리지 않는다. 가려진 상위 댓글은 작성자 본인에게는 빈자리가 아니라
  원래 내용과 `status: hidden`으로 온다. 남은 답글이 없거나 모두 차단으로 보이지
  않으면 빈자리도 없다.
- 차단으로 보이지 않는 상위 댓글은 지워지거나 가려지지 않았으면 빈자리도 남기지 않는다. 그 아래에 다른 사람이 단 답글은
  그대로 오고, 앱은 상위 댓글 없이 제자리에 들여 보여 준다.
- 앱은 답글에 답할 때 입력칸에 「@이름 」을 미리 넣는다. 원댓글에 답할 때는 넣지 않는다. 서버에는 본문 글자일 뿐이다.
- 신고 사유는 챌린지와 같은 copyright·inappropriate·spam·duplicate·other이고, 옛 앱의 abuse·sexual·privacy도 받는다.
  자기 글·댓글 신고는 400 `cannot_report_own`, 같은 대상 재신고는 409 `already_reported`, 없는 대상은 404 `target_not_found`. 서로 다른 세 사람의 처리 전
  신고가 모이면 대상이 가려진다(`status: hidden`). 가려진 글·댓글은 남에게 보이지 않고 작성자에게만 `status: hidden`으로 보인다.
  답글이 남은 가려진 댓글은 남에게 내용 없는 빈자리 행으로만 온다(위 「빈자리 행」).
  가려진 글에는 댓글을 달 수 없다. 되살리는 API는 없고 운영이 DB에서 푼다(아래).
- 가린 글·댓글 되살리기: 운영이 한 트랜잭션에서 대상의 `status`를 visible로 바꾸고, 그 대상의 처리 전(pending) 신고를 dismissed로
  닫는다. 가리기는 처리 전 신고의 서로 다른 신고자 수로 세므로, 신고를 pending으로 두면 다음 신고 하나에 다시 가려진다.

  ```sql
  BEGIN;
  UPDATE community_posts SET status = 'visible' WHERE id = '<글 id>' AND status = 'hidden';
  UPDATE community_reports SET status = 'dismissed'
   WHERE target_type = 'post' AND target_id = '<글 id>' AND status = 'pending';
  COMMIT;
  ```

  댓글은 `community_comments`와 `target_type = 'comment'`로 같은 일을 한다.

- 글 사진은 다섯 장까지다(V87 `community_post_images`). 포트폴리오 사진과 같은 길이다 — `POST /v2/community/images`
  (`mime_type`·`size_bytes`, JPEG·PNG·WebP·HEIC, 10MB)로 자리와 서명한 PUT 주소(30분)를 받고 `upload_headers`를 실어
  올린 뒤, 글 쓰기·고치기의 `image_ids`(순서 = 보여 줄 순서)에 넣는다. 확인 단계(`POST /v2/community/images/{id}/complete`)는
  있지만 건너뛰어도 붙일 때 서버가 객체를 확인한다(없는·남의 사진의 확인은 404 `community_image_not_found`). 객체 키는 `community/<user_id>/` 아래다.
- 붙일 수 있는 사진은 본인이 올렸고 올라왔고 다른 글에 붙지 않은 것뿐이다(아니면 400 `invalid_image`, 6장 이상은 400
  `too_many_images`). 고치기에서 `image_ids`를 보내면 그 목록으로 바꾸고 빠진 사진은 떼어 객체를 지운다. 빼면 그대로다.
  글을 지우면 붙은 사진도 지운다. 글에 붙지 않은 올리기는 한 사람이 20장까지 들고 있고(넘으면 429
  `too_many_pending_images`) 24시간 지나면 매시 일이 지운다. 객체 삭제는 모두 정리 장부(`account_cleanup_operations`)가 맡는다.
- 글 응답(상세·목록 모두)의 `images`에 `[{id, url}]`이 순서대로 온다. `url`은 1시간짜리 서명 주소다. 가려진 글은 글째
  남에게 보이지 않으므로 사진도 보이지 않는다. 탈퇴하면 글은 남고 그 사람이 올린 사진은 행·객체 모두 지운다.

- 연습 영상 피드백 요청(SOMA-1307): 내 연습 기록의 영상 하나와 궁금한 점으로 질문 칸에 글을 올린다(`POST /v2/community/feedback-requests`,
  `{video_id, title?, question}` → 201 `{post_id}`, 제목을 비우면 「연습 영상 피드백 부탁드려요」). 요청 글은 평범한 글이라 목록·상세·댓글·
  신고·차단·가림은 게시판 그대로이고, 응답 `feedback_request: {video_status: shared|withdrawn}`이 요청 글임을 알린다(아니면 null, 칸 추가).
  - 영상은 복사하지 않고 `community_post_videos`(V124)가 영상 id 하나만 가리킨다. 대본·AI 코칭 대화·다른 연습 기록은 이 글에 닿는 길이 없다.
    내 영상이 아니면 404 `video_not_found`, 파일을 파기한 영상은 422 `video_not_ready`, 연락처가 있으면 422 `community_contact_info`.
    글과 연결은 한 트랜잭션이라 하나만 남는 일이 없다.
  - 재생은 `GET /v2/community/posts/{post_id}/feedback-video`가 낸다. 부를 때마다 글을 볼 수 있는지(가려짐·차단 → 404 `post_not_found`)와
    철회·글쓴이의 탈퇴·원본 상태를 다시 보고 10분 서명 주소를 새로 낸다. 앱은 글을 열 때 상태를 보여 주려고 한 번, 「영상 보기」를 누를 때마다 다시 부른다. `status`는 `available`(주소·길이 있음) · `withdrawn`(글쓴이가 철회) ·
    `unavailable`(원본 영상이 삭제·파기됐거나, 글쓴이가 그 연습을 지웠거나 탈퇴했거나, 스토리지가 없음)이고 주소는 available 일 때만 있다. 주소를 저장하지 않으므로 철회·삭제 뒤에는
    기존 글과 링크에서도 영상이 나가지 않는다. 요청 글이 아니면 404 `post_not_found`.
  - 공개 철회는 `DELETE /v2/community/posts/{post_id}/feedback-video`(글쓴이만, 남의 글 403 `not_author`, 멱등 204). 글과 댓글은 남고 영상만 막힌다.
    보관함에서 원본을 삭제하면 DB가 연결의 `video_id`를 비우고(SET NULL) 파일만 파기하면 재생이 막혀 둘 다 `unavailable`이다.
    「영상·녹음 보관·활용」에 동의한 글쓴이가 연습을 지우거나 탈퇴하면 파일은 보관 기간 동안 남지만, 다른 회원에게는 바로 `unavailable`이다.
    보관함의 삭제·파기는 요청 글 때문에 막히지 않는다. 요청 글만 지우면 연결만 지워지고 연습 원본은 남는다.
  - 올리기 전 앱은 보는 사람(게시판 회원 누구나)과 얼굴·목소리가 드러날 수 있음을 알리고, 게시를 누르기 전에는 서버에 아무것도 남지 않는다.

- 글·댓글의 작성자 이름을 누르면 그 사람과 1:1 메시지를 연다(SOMA-1039). 규칙은 [community.messages](messages.md)에 있다. 신고 표
  `community_reports`의 대상 종류에 `conversation`(V108)이 더해졌고, 게시판 신고 API(`POST /v2/community/reports`)는 여전히 `post`·`comment`만 받는다.

## 후속에서 정할 것

- 연습·리포트와 사람만 공유하고 데이터는 이어지지 않는다는 원칙을 유지할지. 지금은 연습에서 한 일이 게시판으로 흘러오지 않는다.
- 웹 게시판을 다시 열지. 지금은 앱만 쓴다(웹 게스트는 게이트가 막는다).
