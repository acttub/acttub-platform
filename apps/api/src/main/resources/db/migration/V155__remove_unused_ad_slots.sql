-- 앱이 그리지 않는 광고 칸 셋(분석 화면 위·리포트 위·게시판 글 위)을 등록된 광고와 칸 스위치에서 뺀다.
-- 서버가 이 칸 이름을 더는 모르므로, 남겨 두면 그 칸을 고른 광고를 멈추거나 고칠 때 「모르는 칸」으로 거절된다.
UPDATE public.ads
SET slots = array_remove(array_remove(array_remove(slots, 'analyzing_top'), 'report_top'), 'community_post_top')
WHERE slots && ARRAY['analyzing_top', 'report_top', 'community_post_top'];

DELETE FROM public.ad_slot_switches WHERE slot_key IN ('analyzing_top', 'report_top', 'community_post_top');
