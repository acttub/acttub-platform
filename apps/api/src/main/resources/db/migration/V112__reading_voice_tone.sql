-- 상대역 말투(reading.cloud-voice, SOMA-1231). 대본마다 고품질 목소리의 말투를 고른다: neutral 담담하게(기본) · scene 장면에 맞게.
-- 기존 대본은 neutral 이다. 옛 API 는 이 칸을 모르고 쓰지 않아 기본값이 들어간다.
ALTER TABLE public.scripts ADD COLUMN voice_tone text NOT NULL DEFAULT 'neutral';
ALTER TABLE public.scripts ADD CONSTRAINT ck_scripts_voice_tone
    CHECK ((voice_tone = ANY (ARRAY['neutral'::text, 'scene'::text])));

-- 「장면에 맞게」의 줄마다 연기 지시 태그. 텍스트 모델이 한 번 만든 것을 다시 쓴다. text_hash 는 태그를 만든 때의 줄 글이라
-- 줄 글을 고치면 맞지 않아 다시 만든다. 줄·대본을 지우면 함께 지워진다.
CREATE TABLE public.reading_voice_tags (
    line_id uuid PRIMARY KEY REFERENCES public.script_lines(id) ON DELETE CASCADE,
    text_hash char(64) NOT NULL,
    tag text NOT NULL CHECK (char_length(tag) BETWEEN 1 AND 80),
    model text NOT NULL,
    created_at timestamptz NOT NULL
);
