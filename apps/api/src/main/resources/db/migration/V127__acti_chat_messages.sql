-- 액티한테 질문하기(SOMA-1423, docs/specs/reading/acti-chat.md)의 채팅 기록. 메시지 하나가 한 줄이다.
--
-- 회원마다 채팅은 하나다(회차·대본별 방이 없다). 배우의 질문(role=actor)을 먼저 넣고, 모델이 답하면 같은 request_id 로
-- 액티의 답(role=acti)을 넣는다. 질문만 있고 답이 없는 줄은 아직 답을 기다리는 중이다(겹친 요청을 막는 자리). 모델이 실패하면
-- 질문 줄을 지워 같은 request_id 로 다시 보낼 수 있다.
-- body 는 배우가 보낸 글이거나 액티의 말풍선을 빈 줄로 이은 글이다. reply 는 액티 답의 구조(말풍선·보기·인용)를 담은 JSON 글이고
-- 질문 줄은 NULL 이다. seq 는 넣은 차례이고 기록의 순서와 커서다(같은 시각에 넣은 질문과 답도 차례가 갈린다).
-- 붙인 대본(script_id)·답장한 줄(reply_to_line_id)이 지워지면 연결만 끊긴다(ON DELETE SET NULL). 사람이 지워지면 함께 지워진다.
-- 탈퇴의 리딩 파기도 이 표를 지운다. 게스트는 쓰지 못해 이관할 것이 없다.
-- 더하기만 하는 변경이다: 새 표 하나이고 옛 표는 건드리지 않는다. 옛 서버는 이 표를 모른다.
CREATE TABLE public.acti_chat_messages (
    id uuid NOT NULL PRIMARY KEY,
    seq bigint GENERATED ALWAYS AS IDENTITY,
    user_id uuid NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    request_id uuid NOT NULL,
    role text NOT NULL,
    body text NOT NULL,
    reply text,
    script_id uuid REFERENCES public.scripts(id) ON DELETE SET NULL,
    reply_to_line_id uuid REFERENCES public.script_lines(id) ON DELETE SET NULL,
    created_at timestamp with time zone NOT NULL,
    CONSTRAINT uq_acti_chat_messages_request UNIQUE (user_id, request_id, role),
    CONSTRAINT ck_acti_chat_messages_role CHECK (role IN ('actor', 'acti'))
);

CREATE INDEX ix_acti_chat_messages_user_seq ON public.acti_chat_messages (user_id, seq DESC);
CREATE INDEX ix_acti_chat_messages_script ON public.acti_chat_messages (script_id) WHERE script_id IS NOT NULL;
CREATE INDEX ix_acti_chat_messages_reply_line ON public.acti_chat_messages (reply_to_line_id) WHERE reply_to_line_id IS NOT NULL;
