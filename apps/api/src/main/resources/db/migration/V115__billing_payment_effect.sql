-- 승인된 결제의 효과(SOMA-1284). billing_payments.effect 는 done 결제가 구독 기간이 됐는지(served), 환불 대상으로 알렸는지(refund)를 적는다.
-- 새 서버는 결제를 done 으로 적을 때 pending 으로 두고, 효과를 낸 뒤 served·refund 로 바꾼다. 스케줄러는 10분 넘게 pending 인 done 결제
-- (done 을 적고 효과를 내기 전에 서버가 멈춘 결제)를 다시 집어 효과를 낸다.
-- 더하기만 하는 변경이다: 값이 없는(NULL) 줄은 이 칸이 생기기 전의 결제와 옛 서버가 적은 결제이고, 스케줄러가 집지 않는다. 옛 서버는 이 칸을
-- 모른다. CHECK 없음 — 값은 저장소 문장이 지킨다.
ALTER TABLE public.billing_payments ADD COLUMN effect text;

CREATE INDEX ix_billing_payments_unsettled ON public.billing_payments (updated_at)
    WHERE (status = 'done' AND effect = 'pending');
