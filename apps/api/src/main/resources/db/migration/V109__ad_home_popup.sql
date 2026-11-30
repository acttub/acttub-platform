-- 홈 팝업 광고 칸 home_popup (SOMA-1191).
--
-- 1) 세로형 팝업 이미지 열 ads.image_popup(POPUP 300x400, 업로드 키 ads/popup/… 또는 http(s) 주소). 직접 광고를 home_popup 에
--    붙이면 있어야 한다(AdRules). 다른 규격 열과 같이 NULL 허용이고 CHECK 는 없다(V66 과 같은 방식).
-- 2) 하루 한 번 판정(그날 이 사람·칸의 노출이 있는가)이 읽는 부분 인덱스. ad_events 의 기존 인덱스는 ad_id 가 앞이라 사람으로
--    찾지 못한다.
-- 3) 노출 한 줄 규칙(uq_ad_events_impression, V66: 한 사람·광고·날짜에 한 줄)을 팝업 칸과 나머지 칸으로 나눈다. 같은 광고가
--    그날 다른 칸에서 먼저 노출됐어도 팝업 칸 노출이 자기 줄을 가져야 하루 한 번 판정이 그 줄을 본다. 나머지 칸은 열과 조건이
--    그대로라 배너 동작과 칸별 통계는 바뀌지 않는다.
--
-- 칸 스위치 줄은 넣지 않는다. 전면 칸(SOMA-1085)처럼 ad_slot_switches 에 enabled=true 줄이 있어야 켜지고, 없으면 꺼짐이다.
-- 켜기: INSERT INTO ad_slot_switches(slot_key, enabled) VALUES ('home_popup', true);
--
-- 직전 판 API 와 함께 돌아도 된다: 새 열은 NULL 허용이고, 노출 기록은 대상 없는 ON CONFLICT DO NOTHING 이라 나눈 유니크
-- 인덱스에서도 같은 한 줄 규칙을 지킨다. 기존 줄에는 home_popup 칸이 없어 새 유니크 인덱스가 기존 인덱스와 같은 줄을 덮는다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE public.ads ADD COLUMN image_popup text;

CREATE INDEX ix_ad_events_user_slot_day ON public.ad_events (user_id, slot, day) WHERE event = 'impression';

CREATE UNIQUE INDEX uq_ad_events_impression_other ON public.ad_events (ad_id, user_id, day)
    WHERE event = 'impression' AND slot <> 'home_popup';
CREATE UNIQUE INDEX uq_ad_events_impression_popup ON public.ad_events (ad_id, user_id, day)
    WHERE event = 'impression' AND slot = 'home_popup';
DROP INDEX public.uq_ad_events_impression;
