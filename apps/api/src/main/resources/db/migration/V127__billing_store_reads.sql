-- 스토어 구독(RevenueCat) 조회의 사람별 순번. 동기화와 웹훅은 RevenueCat 을 다시 읽어 구독 줄을 덮어쓰는데, 겹친 두 조회 가운데
-- 먼저 시작한 조회의 응답이 늦게 도착하면 새 기간·상태를 옛 것으로 되돌릴 수 있었다. 조회를 시작하기 직전에 issued 를 하나 올려
-- 순번으로 받고, 결과를 쓸 때 applied < 순번이면 applied 를 순번으로 올리는 갱신과 쓰기를 한 트랜잭션으로 한다. 서버가 여럿이어도
-- 순번은 이 표가 매긴다. 실패한 조회는 applied 를 올리지 않는다.
-- 더하기만 하는 표라 옛 서버와 함께 돌아도 영향이 없다(옛 서버는 이 표를 모르고 순번 없이 쓴다).
CREATE TABLE billing_store_reads (
    user_id uuid NOT NULL PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    issued bigint NOT NULL DEFAULT 0,
    applied bigint NOT NULL DEFAULT 0
);
