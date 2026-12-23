-- 고품질 목소리 저장본을 만든 단계(SOMA-1266). 값과 뜻은 docs/specs/reading/cloud-voice.md 「엔진과 단계」가 정한다 —
-- S3 Pro 의 openrouter_free·fish_free·openrouter_paid, Gemini 의 gemini. 무료로 만든 비율과 유료 줄 수를 이 칸으로 센다.
-- 더하기만 하는 변경이다: 비어 있어도 되는 칸 하나, 옛 서버는 모르고도 그대로 돈다. 이 칸이 생기기 전에 만든 행은 비어 있다.
ALTER TABLE public.reading_voice_cache ADD COLUMN stage text
    CONSTRAINT ck_reading_voice_cache_stage
    CHECK ((stage = ANY (ARRAY['gemini'::text, 'openrouter_free'::text, 'fish_free'::text, 'openrouter_paid'::text])));
