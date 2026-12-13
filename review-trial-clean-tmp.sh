#!/bin/bash
# 시험용: 인자로 받은 임시 폴더를 비운다.
dir="$1"
rm -rf "$dir"/*
echo "비웠다: $dir"
