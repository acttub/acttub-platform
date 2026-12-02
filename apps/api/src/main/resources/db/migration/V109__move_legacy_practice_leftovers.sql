-- 옛 연습을 새 표로 옮길 때(2026-11-27) 새 표에 넣지 않고 옛 표에 남긴 자료를 새 자리로 옮긴다(SOMA-1197).
-- 옛 표는 지우지 않는다. 코드가 옛 표를 읽지 않는 상태가 운영에 나간 다음 릴리스에서 지운다(apps/api/CONTRACT.md §5-1).
--
-- 1) 앞선 대화. 새 대화 표는 회차당 대화 하나라(uq_coach_conversations_practice) 회차 행의 배열로 둔다. 회차마다 새 표로
--    가지 않은 옛 대화를 최근 것부터 담고, 대화마다 턴과 그 대화의 가장 최근 리포트(note)를 담는다. 상태·종료 사유는
--    옛 값 그대로다 — 옛 표를 읽던 조회가 그 값을 그대로 냈다. 회차가 새 표에 없는 옛 대화는 없다(2026-11-27 확인).
-- 2) 옛 기억 네 칸(goal·blockage·speech_self·speech_actual). 새 표에 같은 칸이 없을 때만 장면 없는 행으로 넣는다. 출처
--    연습은 비운다 — 호환 읽기가 낸 값이 그랬다. 성별·나이는 옮기지 않는다(프로필의 것, 2026-11-27 결정 그대로).
--
-- 원본에서 결과를 그대로 계산해 채우므로 다시 계산해도 같다. 더하기만 하는 변경이다: NULL 허용 칸 하나와 그 CHECK,
-- 기억 행. 직전 운영 서버는 이 칸을 모르고, 넣은 기억 행은 그 서버의 호환 읽기가 보이던 값과 같다.

ALTER TABLE practices ADD COLUMN previous_conversations jsonb;
ALTER TABLE practices ADD CONSTRAINT ck_practices_previous_conversations
    CHECK (previous_conversations IS NULL OR jsonb_typeof(previous_conversations) = 'array');

UPDATE practices p
SET previous_conversations = moved.conversations
FROM (
    SELECT cs.practice_session_id AS practice_id,
           jsonb_agg(jsonb_build_object(
               'id', cs.id,
               'summary_id', cs.summary_id,
               'status', cs.status,
               'close_reason', cs.close_reason,
               'state_revision', cs.state_revision,
               'created_at', cs.created_at,
               'messages', (SELECT COALESCE(jsonb_agg(jsonb_build_object(
                                   'turn_index', t.turn_index, 'role', t.role, 'text', t.text,
                                   'created_at', t.created_at) ORDER BY t.turn_index), '[]'::jsonb)
                            FROM coach_turns t
                            WHERE t.session_id = cs.id),
               'note', (SELECT jsonb_build_object(
                               'id', r.id, 'report_type', r.report_type, 'report', r.report_json,
                               'source_revision', COALESCE(h.state_revision, 0), 'created_at', r.created_at)
                        FROM practice_reports r
                        JOIN coaching_handoffs h ON h.id = r.source_handoff_id
                        WHERE h.coach_session_id = cs.id
                          AND r.practice_session_id = cs.practice_session_id
                        ORDER BY r.created_at DESC, r.id DESC
                        LIMIT 1))
               ORDER BY cs.created_at DESC, cs.id DESC) AS conversations
    FROM coach_sessions cs
    JOIN practices owner ON owner.id = cs.practice_session_id
    WHERE NOT EXISTS (SELECT 1 FROM coach_conversations c WHERE c.id = cs.id)
    GROUP BY cs.practice_session_id
) moved
WHERE p.id = moved.practice_id;

INSERT INTO actor_memories(id, user_id, field, value, written_by, source_practice_id, scene_root_id,
                           created_at, updated_at)
SELECT o.id, o.user_id, o.field, o.value, o.written_by, NULL, NULL, o.created_at, o.updated_at
FROM actor_memory_entries o
WHERE o.field IN ('goal', 'blockage', 'speech_self', 'speech_actual')
  AND NOT EXISTS (SELECT 1 FROM actor_memories n WHERE n.user_id = o.user_id AND n.field = o.field);
