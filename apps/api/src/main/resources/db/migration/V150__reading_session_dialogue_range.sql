-- 줄의 종류를 대사에서 지문·장면으로 고칠 때 그 줄을 구간 시작·끝이나 진행 위치로 가리키던 회차를 옮기지 않아, 대사가 아닌 줄을 가리키는
-- 회차가 남았다. 이제 고칠 때 옮긴다. 이미 남은 회차를 같은 규칙으로 한 번 옮긴다: 시작은 구간의 첫 대사, 끝은 마지막 대사, 위치는 그 줄 뒤의
-- 첫 대사(없으면 구간의 마지막 대사). 구간에 대사가 하나도 없으면 옮길 자리가 없어 그대로 둔다. 회차의 고친 시각은 바꾸지 않는다.
WITH ranges AS (
    SELECT rs.id, rs.script_id, s.ordinal AS first_ordinal, e.ordinal AS last_ordinal, c.ordinal AS current_ordinal,
           s.kind <> 'dialogue' AS start_broken, e.kind <> 'dialogue' AS end_broken,
           coalesce(c.kind <> 'dialogue', false) AS current_broken
    FROM public.reading_sessions rs
    JOIN public.script_lines s ON s.id = rs.start_line_id
    JOIN public.script_lines e ON e.id = rs.end_line_id
    LEFT JOIN public.script_lines c ON c.id = rs.current_line_id
), moves AS (
    SELECT r.*,
           (SELECT l.id FROM public.script_lines l
            WHERE l.script_id = r.script_id AND l.kind = 'dialogue' AND l.ordinal BETWEEN r.first_ordinal AND r.last_ordinal
            ORDER BY l.ordinal LIMIT 1) AS first_dialogue,
           (SELECT l.id FROM public.script_lines l
            WHERE l.script_id = r.script_id AND l.kind = 'dialogue' AND l.ordinal BETWEEN r.first_ordinal AND r.last_ordinal
            ORDER BY l.ordinal DESC LIMIT 1) AS last_dialogue,
           (SELECT l.id FROM public.script_lines l
            WHERE l.script_id = r.script_id AND l.kind = 'dialogue' AND l.ordinal BETWEEN r.current_ordinal AND r.last_ordinal
            ORDER BY l.ordinal LIMIT 1) AS next_dialogue
    FROM ranges r
    WHERE r.start_broken OR r.end_broken OR r.current_broken
)
UPDATE public.reading_sessions rs
SET start_line_id = CASE WHEN m.start_broken THEN m.first_dialogue ELSE rs.start_line_id END,
    end_line_id = CASE WHEN m.end_broken THEN m.last_dialogue ELSE rs.end_line_id END,
    current_line_id = CASE WHEN m.current_broken THEN coalesce(m.next_dialogue, m.last_dialogue) ELSE rs.current_line_id END
FROM moves m
WHERE m.id = rs.id AND m.first_dialogue IS NOT NULL;
