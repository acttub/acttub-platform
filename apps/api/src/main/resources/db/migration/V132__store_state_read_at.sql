-- 스토어 구독 상태를 언제 읽었는지 남긴다(docs/specs/billing/subscription.md 「동기화 API」).
--
-- 앱의 동기화와 RevenueCat 웹훅은 저마다 RevenueCat 을 읽고 같은 구독 줄에 쓴다. 더 늦게 읽은 상태가 남도록 읽기를 시작한 시각을 함께
-- 적고, 그보다 먼저 읽은 값은 쓰지 않는다. 비어 있으면(예전 줄, 토스 줄) 늘 쓴다.
--
-- 더하기만 하는 변경이다: NULL 을 허용하는 칸 하나. 직전 서버는 이 칸을 읽지도 쓰지도 않아 되돌려도 뜬다.
ALTER TABLE public.billing_subscriptions ADD COLUMN store_read_at timestamp with time zone;
