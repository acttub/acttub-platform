-- 다시 받아쓰기의 하루 한도를 녹음 행이 아니라 모델을 부른 횟수로 센다. 녹음을 지우거나 같은 줄을 다시 올려도 줄지 않는다.
-- 사람마다 하루 한 행인 표에 칸을 더한다(lines 는 고품질 목소리로 새로 만든 줄 수 그대로다).
ALTER TABLE public.reading_voice_usage
    ADD COLUMN retranscriptions integer DEFAULT 0 NOT NULL,
    ADD CONSTRAINT reading_voice_usage_retranscriptions_check CHECK ((retranscriptions >= 0));

-- 한도를 세던 색인이다. 이제 쓰지 않는다.
DROP INDEX public.idx_reading_recording_retranscripts_transcribed;
