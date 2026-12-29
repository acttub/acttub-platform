-- 게시판 글·댓글 쓰기의 재전송(docs/specs/common.md 「요청 재전송」). 응답을 받지 못한 앱이 같은 요청을 다시 보내도 글·댓글·알림이
-- 두 번 생기지 않게, 앱이 만든 요청 id 와 본문의 지문을 행에 둔다. 요청 id 는 쓴 사람마다 유일하다.
-- 더하기만 하는 변경이다: nullable 칸과 부분 색인. 요청 id 를 보내지 않는 앱과 직전 서버가 쓰는 행은 둘 다 비어 있다.
ALTER TABLE public.community_posts
    ADD COLUMN request_id uuid,
    ADD COLUMN request_fingerprint char(64),
    ADD CONSTRAINT ck_community_posts_request CHECK ((request_id IS NULL) = (request_fingerprint IS NULL));
CREATE UNIQUE INDEX uq_community_posts_author_request ON public.community_posts (author_id, request_id)
    WHERE request_id IS NOT NULL;

ALTER TABLE public.community_comments
    ADD COLUMN request_id uuid,
    ADD COLUMN request_fingerprint char(64),
    ADD CONSTRAINT ck_community_comments_request CHECK ((request_id IS NULL) = (request_fingerprint IS NULL));
CREATE UNIQUE INDEX uq_community_comments_author_request ON public.community_comments (author_id, request_id)
    WHERE request_id IS NOT NULL;
