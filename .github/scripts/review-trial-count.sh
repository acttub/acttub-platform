#!/usr/bin/env bash
# 리뷰 시험용 파일(SOMA-1267 시험 PR, 머지하지 않는다). 주어진 폴더의 파일 수를 센다.
find "${1:?폴더를 주세요}" -type f | wc -l
