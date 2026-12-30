-- 대본 줄을 지우면 그 줄을 가리키는 녹음과 회차를 줄마다 표 전체에서 찾았다. 외래 키가 색인으로 찾게 한다.
-- current_line_id 는 진행 저장이 매번 바꿔 색인도 함께 고치지만, 그 비용보다 큰 대본을 지울 때 줄마다 회차 표를 훑는 비용이 훨씬 크다.
CREATE INDEX idx_reading_recordings_line ON public.reading_recordings (line_id);
CREATE INDEX idx_reading_sessions_start_line ON public.reading_sessions (start_line_id);
CREATE INDEX idx_reading_sessions_end_line ON public.reading_sessions (end_line_id);
CREATE INDEX idx_reading_sessions_current_line ON public.reading_sessions (current_line_id);

-- 채점 워커가 다음 보고서를 고를 때 그 사람이 최근에 몇 번 채점받았는지 센다.
CREATE INDEX idx_reading_pronunciation_reports_user ON public.reading_pronunciation_reports (user_id, updated_at);
