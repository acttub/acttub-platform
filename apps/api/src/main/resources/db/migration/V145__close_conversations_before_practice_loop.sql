-- 연습 루프(2026-09-24)가 나오기 전에 시작해 아직 열려 있는 코치 대화를 닫는다.
--
-- 그 대화에 답하던 옛 코치를 코드에서 지웠다. 답만 막고 열어 두면 앱에는 이어 갈 수 있는 대화로 보이고, 묶음마다 진행 중인
-- 회차는 하나뿐이라(uq_practices_open_root) 같은 묶음의 다음 회차도 시작하지 못한다. 닫으면 대화는 그대로 읽히고, 이어하기는
-- 409 conversation_not_resumable, 다음 회차 시작은 된다.
--
-- 연습 루프로 시작한 대화는 첫 코치 말을 저장할 때 state 에 practice_loop 를 남긴다. 메시지가 아직 없는 대화는 새 코치가
-- 첫 말을 쓰므로 그대로 둔다. 마지막으로 말한 때가 바뀌어 보이지 않게 updated_at 은 고치지 않는다.
WITH closed AS (
    UPDATE public.coach_conversations c
       SET status = 'closed', close_reason = 'unknown', closed_at = c.updated_at
     WHERE c.status = 'open'
       AND jsonb_typeof(c.state -> 'practice_loop') IS DISTINCT FROM 'object'
       AND EXISTS (SELECT 1 FROM public.coach_messages m WHERE m.conversation_id = c.id)
    RETURNING c.practice_id
)
UPDATE public.practices p
   SET stage = 'closed', close_reason = 'conversation_closed'
  FROM closed
 WHERE p.id = closed.practice_id;
