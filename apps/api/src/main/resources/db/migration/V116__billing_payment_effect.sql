-- 승인된 결제의 효과(SOMA-1284). billing_payments.effect 는 done 결제가 구독 기간이 됐는지(served), 되지 못해 환불 대상으로 알렸는지(refund)를 적는다.
-- 새 서버는 done 과 구독 기간을 한 트랜잭션에서 적는다. 구독 기간이 되면 served, 되지 못하면 pending 이고, 환불 알림을 보낸 뒤 refund 로 바꾼다.
-- 스케줄러는 10분 넘게 pending 인 결제(알리기 전에 서버가 멈춘 결제)를 다시 집어 알린다.
-- 더하기만 하는 변경이다: 값이 없는(NULL) 줄은 이 칸이 생기기 전의 결제와 옛 서버가 적은 결제이고, 스케줄러가 집지 않는다. 옛 서버는 이 칸을
-- 모른다. CHECK 없음 — 값은 저장소 문장이 지킨다.
ALTER TABLE public.billing_payments ADD COLUMN effect text;

CREATE INDEX ix_billing_payments_unsettled ON public.billing_payments (updated_at)
    WHERE (status = 'done' AND effect = 'pending');
