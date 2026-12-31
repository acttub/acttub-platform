#!/usr/bin/env bash
# 스키마가 바뀌는 PR에서 실행하고 결과를 함께 커밋한다. API 시험과 같은 JDK와 Docker가 필요하다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
fingerprint=src/test/resources/baseline-schema-fingerprint.txt
tmp="$(mktemp .fingerprint.XXXXXX)"
trap 'rm -f "$tmp"' EXIT
./gradlew --quiet regenerateFingerprint --args="$tmp"
test -s "$tmp"
chmod 644 "$tmp"
mv "$tmp" "$fingerprint"
wc -l "$fingerprint"
echo "다음은 apps/api 에서 ./gradlew test --tests '*FlywayBaselineTest*' 로 확인하세요."
