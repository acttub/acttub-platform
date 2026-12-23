-- SOMA-1307 연습 영상 피드백 요청. 요청 글(community_posts)이 내 연습 영상(videos)을 복사하지 않고 가리키기만 한다.
-- 글을 지우면 연결도 지워지고(CASCADE), 원본 영상 행이 지워지면 연결만 남는다(SET NULL) — 어느 쪽이든 재생 주소가 더 나가지 않는다.
-- withdrawn_at 은 글쓴이가 공개를 철회한 시각이다. 글과 댓글은 남고 영상만 보이지 않는다.
CREATE TABLE public.community_post_videos (
    id uuid NOT NULL,
    video_id uuid,
    duration_ms integer NOT NULL,
    withdrawn_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT community_post_videos_pkey PRIMARY KEY (id),
    CONSTRAINT community_post_videos_post_fkey FOREIGN KEY (id) REFERENCES public.community_posts(id) ON DELETE CASCADE,
    CONSTRAINT community_post_videos_video_fkey FOREIGN KEY (video_id) REFERENCES public.videos(id) ON DELETE SET NULL,
    CONSTRAINT ck_community_post_videos_duration CHECK ((duration_ms > 0))
);
CREATE INDEX idx_community_post_videos_video ON public.community_post_videos USING btree (video_id) WHERE (video_id IS NOT NULL);
