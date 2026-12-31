-- 「분석 끝나면 영상 바로 지우기」를 서버가 지킨다(docs/specs/practice/start.md).
--
-- 지금까지는 앱이 폰에만 적어 두고 노트 화면을 열 때 파기를 요청했다. 앱을 지우거나 폰을 바꾸면 영상이 남았다.
-- video_purge_after 는 그 회차의 영상 파일을 늦어도 언제 지울지다. 고르지 않은 회차와 이미 지운 회차는 비어 있다.
-- 대화가 닫히면 이 시각을 기다리지 않고 지운다. 고르는 조건은 PostgresPracticeRepository.dueVideoPurges 에 있다.
--
-- 더하기만 하는 변경이다: 비어 있을 수 있는 칸 하나와 그 칸이 찬 행만 담는 색인 하나. 직전 서버는 이 칸을 모르고 그대로 돈다.
ALTER TABLE public.practices ADD COLUMN video_purge_after timestamp with time zone;

CREATE INDEX idx_practices_video_purge ON public.practices (video_purge_after) WHERE video_purge_after IS NOT NULL;
