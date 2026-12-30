-- 공지 포스터를 처음 켠 시각. 앱의 공지사항 목록은 한 번이라도 켠 것만 낸다.
-- 지금 꺼져 있고 만든 뒤 고친 적이 없는 행만 켠 적 없는 초안으로 본다. 나머지는 지금처럼 목록에 남는다.
ALTER TABLE public.app_posters ADD COLUMN first_active_at timestamp with time zone;

UPDATE public.app_posters
SET first_active_at = created_at
WHERE active OR updated_at <> created_at;
