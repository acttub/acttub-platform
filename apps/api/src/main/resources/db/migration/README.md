# 마이그레이션

API가 기동하는 도중에 Flyway가 이 디렉토리를 적용한다. 스키마 소유 규칙의 정본은
[CONTRACT §5-5](../../../../../CONTRACT.md#5-5-flyway-가-스키마를-소유한다)이고, V1 동결과 fingerprint 는 `FlywayBaselineTest` 가 지킨다.

- 스키마를 바꿀 때는 이 디렉토리에서 가장 큰 번호 다음으로 `V<번호>__<설명>.sql` 새 파일을 만든다(설명은
  소문자 snake_case).
- `V1__baseline.sql`은 고칠 수 없어 머리 주석의 `scripts/regen-baseline.sh 가 만든다`가 낡은 채 남았다. 그
  스크립트는 없다 — 그 주석 대신 `FlywayBaselineTest`를 믿는다.
- `lock_timeout` 은 파일에 쓰지 않는다. `beforeEachMigrate.sql` 이 마이그레이션마다 건다(마이그레이션이 아니라
  Flyway 콜백이다). 이유와 덮어쓰는 법은 CONTRACT §5-5.
