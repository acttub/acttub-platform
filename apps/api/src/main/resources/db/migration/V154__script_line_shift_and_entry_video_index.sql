-- 대사를 끼우거나 나눌 때 뒤의 줄을 한 문장으로 민다. 유일 제약이 줄마다 바로 검사되면 +1 을 한 번에 할 수 없다.
ALTER TABLE public.script_lines DROP CONSTRAINT uq_script_lines_script_ordinal;
ALTER TABLE public.script_lines
    ADD CONSTRAINT uq_script_lines_script_ordinal UNIQUE (script_id, ordinal) DEFERRABLE INITIALLY IMMEDIATE;

-- 보관함 목록과 영상 하나가 영상마다 참여작을 센다. 색인이 없어 참여작 전체를 영상 수만큼 읽었다.
CREATE INDEX ix_challenge_entries_video ON public.challenge_entries USING btree (video_id);
