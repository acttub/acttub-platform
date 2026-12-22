-- 게시판 댓글·답글 알림(SOMA-1304). 챌린지 알림 표(notifications)를 그대로 쓴다.
-- 사건 두 종류(post_commented, comment_replied)를 더하고, 게시판 알림은 챌린지 대신 글(post_id)과 댓글(community_comment_id)을 가리킨다.
-- 더하기·느슨하게 하기만 한다: 챌린지 알림 행은 그대로 제약을 통과하고 옛 서버는 새 종류를 읽지 않는다.
-- 익명 작성자의 알림은 actor_user_id 를 비워 두어 알림 행에서 신원을 알 수 없다.
ALTER TABLE public.notifications
    ALTER COLUMN challenge_id DROP NOT NULL,
    ADD COLUMN post_id uuid REFERENCES public.community_posts(id) ON DELETE CASCADE,
    ADD COLUMN community_comment_id uuid REFERENCES public.community_comments(id) ON DELETE CASCADE,
    DROP CONSTRAINT ck_notifications_kind,
    ADD CONSTRAINT ck_notifications_kind CHECK (kind IN
        ('entry_liked','entry_commented','challenge_ended','entry_ai_report_ready','post_commented','comment_replied')),
    DROP CONSTRAINT ck_notifications_entry,
    ADD CONSTRAINT ck_notifications_entry CHECK ((kind IN ('challenge_ended','post_commented','comment_replied')) = (entry_id IS NULL)),
    DROP CONSTRAINT ck_notifications_actor,
    ADD CONSTRAINT ck_notifications_actor CHECK
        (kind IN ('entry_liked','entry_commented','post_commented','comment_replied') OR actor_user_id IS NULL),
    ADD CONSTRAINT ck_notifications_target CHECK (
        (kind IN ('post_commented','comment_replied') AND post_id IS NOT NULL AND community_comment_id IS NOT NULL AND challenge_id IS NULL)
        OR (kind NOT IN ('post_commented','comment_replied') AND post_id IS NULL AND community_comment_id IS NULL AND challenge_id IS NOT NULL));
CREATE INDEX ix_notifications_post ON public.notifications (post_id) WHERE post_id IS NOT NULL;
CREATE INDEX ix_notifications_community_comment ON public.notifications (community_comment_id) WHERE community_comment_id IS NOT NULL;
