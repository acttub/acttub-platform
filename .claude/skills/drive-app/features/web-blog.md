# 웹 블로그 (app.blog)

운영자가 운영 경로로 게시한 글을 방문자가 웹 「블로그」 목록에서 찾아 읽는다. 초안으로 내린 글은 공개 목록과 상세에서 사라진다. 스펙: [app.blog](../../../../docs/specs/app/blog.md).

## Sub-features

- `blog-list`: 「블로그」 목록에 게시한 글 제목이 보인다.
- `blog-read`: 글을 누르면 제목(h1), 분류·날짜·읽는 시간, 본문 문단이 보인다.
- `blog-unpublish`: 초안으로 내리면 공개 상세가 404 `post_not_found`다.
- `blog-category`: 분류 탭(`nav` 「분류」의 전체·연습법·입시·오디션·액터브 소식)으로 목록을 거른다. 아직 흐름 파일 없음.

## How to get to it (user POV)

- 랜딩 위 메뉴 「블로그」 → 글 카드(`/blog` → `/blog/<slug>`). 흐름 파일이 이 입구를 쓴다.
- 「블로그」 목록의 분류 탭 → 글 카드.
- 글 주소로 바로 연다(`/blog/<slug>`).

## Driving it with drive.sh

Preconditions:

- `$V doctor`가 모두 `ok`다.
- 새 DB에는 서버 글이 없다. 목록에는 코드에 든 가이드 글만 보인다. 그래서 먼저 운영 경로로 글을 게시한다(운영자의 경로라서 화면 밖 준비로 쓴다).

- **글을 게시한다.** `$V api POST /v2/admin/blog/posts '{"slug":"drive-skill-post","title":"drive-app 블로그 글","summary":"drive-app 흐름이 만든 글","category":"news","body_markdown":"이 문단은 drive-app 흐름이 게시한 글의 본문이다.","app_cta":"none","status":"published"}' --token drive-admin-token --save blog-create`를 돌린다. `HTTP 201`이다. 다음 단계에 쓸 글 id는 `id=$(sed -n 2p "$($V evidence)/api/blog-create.txt" | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')`로 꺼낸다(저장 파일은 1줄 요청, 2줄 응답 본문, 3줄 `HTTP` 상태다).
- **목록에서 찾아 읽는다.** `$V web-run web-blog.js`를 돌린다. 「블로그」 h1과 글 제목이 있는 `01-blog-list.jpg`가 생긴다. 이어서 제목 h1과 본문 문단이 있는 `02-blog-post.jpg`·`02-blog-post.aria.txt`가 생기고, `run.log`에 `CHECK ok 본문 문단이 화면에 보인다`와 `DONE ok`가 찍힌다.
- **내리면 사라진다.** `$V api PATCH /v2/admin/blog/posts/$id '{"status":"draft"}' --token drive-admin-token --save blog-unpublish`(200) 뒤 `$V api GET /v2/blog/posts/drive-skill-post --save blog-public-after-draft`가 `HTTP 404`, `{"detail":"post_not_found"}`여야 한다.

## Gotchas

- 블로그 API 응답은 개발 서버에서도 5분(`revalidate = 300`) 캐시된다(`apps/web/.next/dev/cache/fetch-cache`). 캐시 키가 API 주소라 지난 실행의 글이 먼저 나오므로 `up`이 이 캐시를 비운다. 같은 실행 안에서 목록을 본 뒤 글을 바꾸면 5분 동안 옛 목록이 나올 수 있다. 그때는 `down`·`up` 뒤에 다시 돌린다.
- 흐름 파일의 제목·본문 글자는 게시 단계의 JSON과 같아야 한다. 하나를 바꾸면 둘 다 고친다.
- 같은 slug로 다시 게시하면 409 `slug_taken`이다. 같은 실행에서 되풀이하려면 slug를 바꾸거나 `down`·`up` 뒤에 한다.
- 표지 그림 올리기(`POST /v2/admin/blog-images`)는 파일 저장소가 없어 이 스택에서는 막힌다.
