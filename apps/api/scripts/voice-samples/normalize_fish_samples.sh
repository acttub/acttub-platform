#!/usr/bin/env bash
# S3 Pro 목소리 샘플(fish-<자리>.mp3, 문장 「안녕하세요, 오늘 같이 연습해요.」)을 서버가 캐시에 넣는 소리 크기와 같은 -16 LUFS 로 맞춰
# 리소스에 이름별로 넣는다. 봉우리가 -1 dBTP 를 넘으면 덜 키운다. ffmpeg 가 필요하다.
#   apps/api/scripts/voice-samples/normalize_fish_samples.sh <fish-F1.mp3 … fish-M5.mp3 가 든 폴더>
set -euo pipefail

SOURCE="${1:?fish-<자리>.mp3 가 든 폴더를 준다}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="$HERE/../../src/main/resources/reading/voice-samples"
TARGET=-16
CEILING=-1

# 자리 → 리소스 이름(voice-sets.json 의 s3-pro 목록이 가리키는 파일)
NAMES="F1:yuna F2:seoyun F3:seoyeon F4:hyesu F5:mikyeong M1:dohyeon M2:doyun M3:minsu M4:taeo M5:jihoon"

for pair in $NAMES; do
	preset="${pair%%:*}"
	name="${pair#*:}"
	input="$SOURCE/fish-$preset.mp3"
	report="$(ffmpeg -hide_banner -nostats -i "$input" -af ebur128=peak=true -f null - 2>&1)"
	loudness="$(awk '/Integrated loudness/{getline; print $2}' <<<"$report")"
	peak="$(awk '/True peak/{getline; print $2}' <<<"$report")"
	gain="$(awk -v t="$TARGET" -v i="$loudness" -v p="$peak" -v c="$CEILING" \
		'BEGIN { g = t - i; if (p + g > c) g = c - p; printf "%.2f", g }')"
	ffmpeg -hide_banner -loglevel error -y -i "$input" -af "volume=${gain}dB" -ac 1 -ar 44100 -b:a 128k "$OUT/fish-$name.mp3"
	echo "$preset fish-$name.mp3 ${loudness} LUFS, ${gain} dB"
done
