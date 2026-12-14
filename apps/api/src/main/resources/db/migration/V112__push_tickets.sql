-- Expo 가 받아 간 푸시의 ticket (SOMA-1238). 보낸 뒤 15분이 지나면 이 id 로 영수증(getReceipts)을 읽어, FCM·APNs 가
-- "등록되지 않은 기기"로 버린 토큰을 push_tokens 에서 지운다. ticket 만 읽던 때는 앱을 다시 깐 폰의 죽은 토큰이 쌓였다.
-- 더하기만 하는 변경이다: 새 테이블 하나, 옛 서버는 모르고도 그대로 돈다.
--
-- Expo 는 영수증을 24시간 뒤 지우므로 행도 그 안에서 지운다. 사람은 토큰 행으로만 가리킨다 — 토큰 행이 지워지면(로그아웃·탈퇴·
-- 토글 셋 끔·게스트 옮기기·등록되지 않은 기기) 그 토큰의 ticket 도 함께 지워진다.
-- claimed_until 은 영수증을 읽는 중인 프로세스가 잡아 둔 시각이다. 그 시각이 지나도록 행이 남으면 다른 회차가 다시 읽는다.
CREATE TABLE public.push_tickets (
    ticket_id text PRIMARY KEY,
    push_token_id uuid NOT NULL REFERENCES public.push_tokens(id) ON DELETE CASCADE,
    sent_at timestamptz DEFAULT now() NOT NULL,
    claimed_until timestamptz
);
CREATE INDEX idx_push_tickets_sent ON public.push_tickets (sent_at);
CREATE INDEX idx_push_tickets_token ON public.push_tickets (push_token_id);
