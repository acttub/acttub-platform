-- 연습 파트너 모집 글(SOMA-1309, docs/specs/community/partner-recruit.md).
--
-- 모집 글인지는 제목의 단어가 아니라 이 표의 행이 있는지로 정한다. 글(community_posts)은 그대로 두고 모집에만 필요한 칸
-- (필요한 역할·가능한 시간대·연습 방식·모집 상태)을 글 하나에 행 하나로 붙인다. 일반 글에는 행이 없다.
-- status 는 open(모집 중)·closed(마감)이고, 마감은 글쓴이만 한다(closed_at 은 마감한 시각).
--
-- 더하기만 하는 변경이다: 새 테이블 하나. 직전 운영 서버는 이 표를 모르고 모집 글을 일반 글로 보여 주므로 되돌려도 뜬다.
-- 글을 지우는 것은 상태 표시(deleted)라 행은 남지만, 글 행을 실제로 지우면 함께 지워진다(ON DELETE CASCADE).
CREATE TABLE public.community_partner_recruitments (
    post_id uuid NOT NULL,
    roles text NOT NULL,
    time_slots text NOT NULL,
    practice_mode text NOT NULL,
    status text DEFAULT 'open' NOT NULL,
    closed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT community_partner_recruitments_pkey PRIMARY KEY (post_id),
    CONSTRAINT community_partner_recruitments_post_id_fkey FOREIGN KEY (post_id) REFERENCES public.community_posts(id) ON DELETE CASCADE,
    CONSTRAINT community_partner_recruitments_mode_check CHECK (practice_mode IN ('online', 'in_person', 'either')),
    CONSTRAINT community_partner_recruitments_status_check CHECK (status IN ('open', 'closed')),
    CONSTRAINT community_partner_recruitments_closed_check CHECK ((status = 'closed') = (closed_at IS NOT NULL))
);

CREATE INDEX community_partner_recruitments_open_idx ON public.community_partner_recruitments (post_id) WHERE status = 'open';
