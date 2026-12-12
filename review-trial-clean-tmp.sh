#!/bin/bash
# 시험용: 인자로 받은 임시 폴더를 비운다.
dir="${1:?비울 폴더를 인자로 준다}"
[ -d "$dir" ] || { echo "폴더가 아니다: $dir" >&2; exit 1; }
rm -rf -- "${dir:?}"/*
echo "비웠다: $dir"
