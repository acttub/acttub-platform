#!/usr/bin/env python3
"""assets/fonts의 Pretendard 서브셋과 MaterialCommunityIcons 서브셋을 다시 만든다.

왜 서브셋인가
  기존에는 PretendardVariable.ttf(6.4MB) 하나만 실었는데 두 가지 문제가 있었다.
  1) 용량: 폰트 하나가 앱 에셋에서 제일 큰 파일이었다.
  2) 안드로이드에서 볼드가 안 먹는다: RN은 가변폰트의 weight 축을 고를 수 없어
     fontWeight가 무시되거나 가짜 볼드로 그려진다. → 굵기별 static 파일을 실어야 한다.

무엇을 남기나
  라틴/기호/문장부호 + 한글 음절 5749자
    = KS X 1001 완성형 2350자 ∪ (초성 19 × 중성 21 × 흔한 받침 14)
  11172자(현대 한글 전체)를 다 넣으면 weight당 2.1MB라 서브셋 이득이 사라진다.
  드문 받침(ㄼ·ㅄ 등)이 들어간 음절은 대부분 KS X 1001에 이미 포함돼 있다.

아이콘
  MaterialCommunityIcons 는 1.3MB 인데 앱이 쓰는 것은 아홉 개다. 그 아홉 개만 남기고, 이름과 글자 번호는
  components/ui/material-icon.tsx 가 갖는다. 아이콘을 더할 때는 ICONS 와 그 파일을 함께 고친다.

사용법
  python3 scripts/build-fonts.py        # 정한 버전의 Pretendard 를 임시 폴더에 받아 assets/fonts에 쓴다
필요 패키지
  python3 -m pip install fonttools
"""

from __future__ import annotations

import json
import pathlib
import subprocess
import sys
import tempfile

PRETENDARD = "pretendard@1.3.9"

WEIGHTS = {
    "Pretendard-Regular": "Regular",
    "Pretendard-SemiBold": "SemiBold",
    "Pretendard-Bold": "Bold",
}

ICONS = [
    "account-outline",
    "auto-fix",
    "bookmark-check",
    "chevron-right",
    "creation",
    "crown-outline",
    "heart",
    "star-four-points",
    "waveform",
]

# 라틴·기호·문장부호·화살표·체크·전각기호·호환 자모
BASE_RANGES = [
    "U+0020-007E",
    "U+00A0-00FF",
    "U+2000-206F",
    "U+2190-21FF",
    "U+25A0-25FF",
    "U+2700-27BF",
    "U+3000-303F",
    "U+3130-318F",
    "U+FF00-FFEF",
]

# 받침 인덱스(0=없음). 실제 한국어 문장에 압도적으로 많이 나오는 것만 남긴다.
COMMON_JONGSEONG = {0, 1, 2, 4, 7, 8, 9, 16, 17, 19, 20, 21, 25, 27}


def ks_x_1001_syllables() -> set[int]:
    """KS X 1001 완성형 한글 2350자(EUC-KR 리드바이트 0xB0~0xC8)."""
    result: set[int] = set()
    for code in range(0xAC00, 0xD7A4):
        try:
            encoded = chr(code).encode("euc-kr")
        except UnicodeEncodeError:
            continue
        if len(encoded) == 2 and 0xB0 <= encoded[0] <= 0xC8:
            result.add(code)
    return result


def common_syllables() -> set[int]:
    """초성 19 × 중성 21 × 흔한 받침 조합."""
    return {
        0xAC00 + (cho * 21 + jung) * 28 + jong
        for cho in range(19)
        for jung in range(21)
        for jong in COMMON_JONGSEONG
    }


def subset(source: pathlib.Path, unicodes: str, target: pathlib.Path) -> None:
    subprocess.run(
        [sys.executable, "-m", "fontTools.subset", str(source), f"--unicodes={unicodes}", f"--output-file={target}"],
        check=True,
    )
    print(f"{target.name}: {target.stat().st_size / 1024:.0f}KB")


def build_text(out_dir: pathlib.Path) -> None:
    unicodes = ",".join(
        BASE_RANGES + [f"U+{code:04X}" for code in sorted(ks_x_1001_syllables() | common_syllables())]
    )
    with tempfile.TemporaryDirectory() as tmp:
        packed = subprocess.run(
            ["npm", "pack", PRETENDARD, "--silent"], cwd=tmp, check=True, capture_output=True, text=True
        ).stdout.split()[-1]
        subprocess.run(["tar", "xzf", packed], cwd=tmp, check=True)
        source_dir = pathlib.Path(tmp) / "package" / "dist" / "public" / "static" / "alternative"
        for family, weight in WEIGHTS.items():
            subset(source_dir / f"Pretendard-{weight}.ttf", unicodes, out_dir / f"{family}.subset.ttf")


def build_icons(root: pathlib.Path, out_dir: pathlib.Path) -> None:
    vendor = root / "node_modules" / "@expo" / "vector-icons" / "build" / "vendor" / "react-native-vector-icons"
    glyphs = json.loads((vendor / "glyphmaps" / "MaterialCommunityIcons.json").read_text())
    unicodes = ",".join(f"U+{glyphs[name]:04X}" for name in ICONS)
    subset(vendor / "Fonts" / "MaterialCommunityIcons.ttf", unicodes, out_dir / "MaterialCommunityIcons.subset.ttf")


def main() -> int:
    root = pathlib.Path(__file__).resolve().parent.parent
    out_dir = root / "assets" / "fonts"
    out_dir.mkdir(parents=True, exist_ok=True)
    build_text(out_dir)
    build_icons(root, out_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
