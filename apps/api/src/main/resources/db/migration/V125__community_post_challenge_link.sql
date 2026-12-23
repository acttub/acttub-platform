-- 대사별 이야기(SOMA-1308): 게시판 글을 공개 챌린지 하나에 묶는다. 문구가 아니라 챌린지 id 로 묶어
-- 같은 문구를 가진 다른 챌린지의 대화가 섞이지 않게 한다. 기존 글은 모두 null(연결 없음)이다.
ALTER TABLE public.community_posts
    ADD COLUMN challenge_id uuid REFERENCES public.challenges(id) ON DELETE SET NULL;

CREATE INDEX ix_community_posts_challenge_created
    ON public.community_posts (challenge_id, created_at DESC, id DESC);
