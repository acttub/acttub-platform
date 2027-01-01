-- 분석과 코치의 답이 영상의 검증값을, 영상 지우기가 예약 행을 영상 번호로 찾는다. 색인이 없어 예약 장부 전체를 읽었다.
CREATE INDEX idx_upload_intents_video ON public.upload_intents USING btree (video_id) WHERE (video_id IS NOT NULL);
