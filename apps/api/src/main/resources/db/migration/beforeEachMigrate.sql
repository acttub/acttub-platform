-- Flyway 가 마이그레이션마다 그 트랜잭션 안에서 먼저 실행한다. 이유와 덮어쓰는 법은 apps/api/CONTRACT.md §5-5.
SET LOCAL lock_timeout = '5s';
