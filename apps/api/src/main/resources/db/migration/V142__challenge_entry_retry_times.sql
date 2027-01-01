-- 모자이크 만들기와 AI 검사가 실패하면 바로 다시 집지 않고 이 시각이 지난 뒤에 집는다. 비어 있으면 바로 집는다.
ALTER TABLE challenge_entries ADD COLUMN mosaic_next_at timestamptz;
ALTER TABLE challenge_entries ADD COLUMN moderation_next_at timestamptz;
