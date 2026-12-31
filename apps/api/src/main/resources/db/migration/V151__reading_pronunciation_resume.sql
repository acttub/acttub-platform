-- 채점 도중 서버나 채점 서비스가 꺼져도 처음부터 다시 하지 않고 남은 줄부터 잇는다.
-- release_count: 채점 서비스나 저장소가 멈춰 되돌린 횟수. retry_at: 이 시각 전에는 다시 집지 않는다(비면 바로).
-- line_scores: 이미 채점한 줄(녹음 id → 녹음 파일·모델·글·점수). 보고서를 닫으면 비운다.
ALTER TABLE public.reading_pronunciation_reports
    ADD COLUMN release_count integer DEFAULT 0 NOT NULL,
    ADD COLUMN retry_at timestamp with time zone,
    ADD COLUMN line_scores jsonb;
