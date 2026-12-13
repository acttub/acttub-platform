#!/usr/bin/env python3
"""verify.sh web-run 의 Aside repl 출력(stdin, stdout 만)을 증거 파일로 푼다.

  web-evidence.py <폴더>

SHOT <이름> <base64>  → <폴더>/<이름>.png 또는 .jpg(바이트로 형식을 가린다)
ARIA <이름> <base64>  → <폴더>/<이름>.aria.txt
나머지 줄(STEP·CHECK·안내)은 <폴더>/run.log 에 남기고 화면에도 찍는다.
repl 은 긴 줄을 나누거나 "[ok | 1234ms]" 상태 줄을 끼우므로, 표식 줄 뒤에 이어지는 base64 만 있는 줄을 이어 붙인다.
"""
import base64
import re
import sys
from pathlib import Path

out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
text = re.sub(r"\[(?:ok|error) \| \d+ms\]", "", sys.stdin.read())
B64 = re.compile(r"^[A-Za-z0-9+/=]+$")
log, items, cur = [], [], None
for line in text.splitlines():
    m = re.match(r"^(SHOT|ARIA) (\S+) ([A-Za-z0-9+/=]*)\s*$", line)
    if m:
        cur = [m.group(1), m.group(2), [m.group(3)]]
        items.append(cur)
        continue
    if cur and B64.match(line.strip()):
        cur[2].append(line.strip())
        continue
    cur = None
    if line.strip():
        log.append(line)
for kind, name, parts in items:
    data = "".join(parts)
    raw = base64.b64decode(data[: len(data) // 4 * 4])
    if kind == "SHOT":
        ext = ".jpg" if raw[:3] == b"\xff\xd8\xff" else ".png"
        path = out / f"{name}{ext}"
    else:
        path = out / f"{name}.aria.txt"
    path.write_bytes(raw)
    log.append(f"{kind} {name} -> {path.name} ({len(raw)} bytes)")
(out / "run.log").write_text("\n".join(log) + "\n", encoding="utf-8")
print("\n".join(log))
