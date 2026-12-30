-- 게시판 댓글의 답글(SOMA-1314). 답글이 가리키는 상위 댓글 칸을 더한다.
-- 더하기만 하는 변경이다: nullable 칸 하나와 색인. 옛 서버는 모르고도 그대로 돈다(null = 일반 댓글).
-- 답글은 한 단계까지만 쓴다. 답글에 답하면 서버가 그 답글의 상위 댓글로 올려 달기 때문에 이 칸은 늘 일반 댓글을 가리킨다.
ALTER TABLE public.community_comments
    ADD COLUMN parent_comment_id uuid REFERENCES public.community_comments(id) ON DELETE SET NULL;
CREATE INDEX idx_community_comments_parent ON public.community_comments (parent_comment_id)
    WHERE parent_comment_id IS NOT NULL;
