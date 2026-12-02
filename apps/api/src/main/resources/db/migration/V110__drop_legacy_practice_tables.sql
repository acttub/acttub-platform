-- 옛 연습 흐름의 다섯 표와 옛 기억 표를 지운다(SOMA-1197). 화면이 보이던 남은 자료는 V109 가 회차 행의 앞선 대화
-- (practices.previous_conversations)와 기억 표(actor_memories)로 옮겼고, 코드가 이 표들을 읽고 쓰지 않는 상태가 운영에
-- 나간 다음 릴리스에서 지운다(apps/api/CONTRACT.md §5-1). 지우기 전 운영 값은 R2 acttub-db-backups 버킷의
-- archive/soma-1197-dropped-legacy-practice/ 에 표마다 CSV 로 남긴다.
--
-- 되돌릴 수 없는 삭제라서 옮긴 것을 먼저 대조하고, 하나라도 어긋나면 멈춘다(마이그레이션이 실패하면 새 API 가 뜨지 않고
-- 직전 API 가 계속 돈다).
--   - 새 표에 없는 옛 연습이 없다.
--   - 대화 표에 없는 옛 대화는 모두 앞선 대화에 있다.
--   - 새 표에 같은 칸이 없는 옛 기억 네 칸이 없다.
--
-- 요약·받아쓰기·옛 작업 장부(summaries·transcripts·external_operations)는 남는다. 옛 연습은 같은 id 로 practices 에 있으므로
-- 요약·받아쓰기의 외래 키는 practices 로 다시 건다 — 계정 행을 지우면(만 14세 미만 닫기) 지금처럼 따라 지워진다. 작업 장부는
-- user_id 의 외래 키로 이미 따라 지워지므로 옛 연습을 가리키던 외래 키만 뗀다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM practice_sessions ps WHERE NOT EXISTS (SELECT 1 FROM practices p WHERE p.id = ps.id)) THEN
        RAISE EXCEPTION 'practice_sessions has rows that are not in practices';
    END IF;
    IF EXISTS (
        SELECT 1 FROM coach_sessions cs
        WHERE NOT EXISTS (SELECT 1 FROM coach_conversations c WHERE c.id = cs.id)
          AND NOT EXISTS (SELECT 1 FROM practices p, jsonb_array_elements(p.previous_conversations) e
                          WHERE p.id = cs.practice_session_id AND e->>'id' = cs.id::text)) THEN
        RAISE EXCEPTION 'coach_sessions has conversations that were not moved';
    END IF;
    IF EXISTS (
        SELECT 1 FROM actor_memory_entries o
        WHERE o.field IN ('goal', 'blockage', 'speech_self', 'speech_actual')
          AND NOT EXISTS (SELECT 1 FROM actor_memories n WHERE n.user_id = o.user_id AND n.field = o.field)) THEN
        RAISE EXCEPTION 'actor_memory_entries has memory fields that were not moved';
    END IF;
END $$;

ALTER TABLE summaries DROP CONSTRAINT summaries_session_id_fkey;
ALTER TABLE summaries ADD CONSTRAINT summaries_session_id_fkey
    FOREIGN KEY (session_id) REFERENCES practices(id) ON DELETE CASCADE;
ALTER TABLE transcripts DROP CONSTRAINT transcripts_session_id_fkey;
ALTER TABLE transcripts ADD CONSTRAINT transcripts_session_id_fkey
    FOREIGN KEY (session_id) REFERENCES practices(id) ON DELETE CASCADE;
ALTER TABLE external_operations DROP CONSTRAINT external_operations_session_id_fkey;

DROP TABLE practice_reports;
DROP TABLE coaching_handoffs;
DROP TABLE coach_turns;
DROP TABLE coach_sessions;
DROP TABLE actor_memory_entries;
DROP TABLE practice_sessions;
