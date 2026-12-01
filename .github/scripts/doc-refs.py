#!/usr/bin/env python3
"""추적하는 Markdown 문서의 저장소 안 참조가 살아 있는지 본다. 어느 디렉터리에서 실행해도 된다.

    python3 .github/scripts/doc-refs.py

- 상대 링크가 가리키는 파일·디렉터리가 있다.
- `#앵커`가 대상 문서의 제목(GitHub 규칙으로 만든 앵커)이나 `<a id>`에 있다.
- 앵커 없는 링크 바로 뒤나 링크 글자 안의 「절 이름」이 대상 문서의 제목에 있다.
- PR 템플릿 검증 목록의 잡 이름이 ci.yml 의 잡 이름(`name:`의 첫 낱말)과 같다.

파일·제목·잡을 지우거나 옮기거나 더하면서 가리키던 문서를 고치지 않는 실수를 막는다. 코드 블록과 인라인 코드 안의 링크,
바깥 주소(`https:` 등), 심볼릭 링크(AGENTS.md)는 보지 않는다. 문제가 있으면 `파일:줄: 이유: 대상`을 찍고 1로 끝난다.
"""
import os
import re
import subprocess
import sys
import urllib.parse

FENCE = re.compile(r"^\s*(```|~~~)")
HEADING = re.compile(r"^#{1,6}\s+(.*?)\s*#*\s*$")
INLINE_CODE = re.compile(r"`[^`]*`")
LINK = re.compile(r"!?\[((?:[^\[\]]|\[[^\]]*\])*)\]\(\s*<?([^)\s>]+)>?(?:\s+\"[^\"]*\")?\s*\)")
REFERENCE = re.compile(r"^\s*\[[^\]]+\]:\s*<?(\S+?)>?(?:\s+\".*\")?\s*$")
HTML_ANCHOR = re.compile(r"<a\s+(?:id|name)=\"([^\"]+)\"", re.I)
SCHEME = re.compile(r"^[a-z][a-z0-9+.-]*:", re.I)
SECTION = re.compile(r"「([^」]+)」")
TEMPLATE = ".github/pull_request_template.md"
WORKFLOW = ".github/workflows/ci.yml"
TEMPLATE_JOB = re.compile(r"^- \[ \] `([^`]+)` 잡")
WORKFLOW_JOB = re.compile(r"^  ([a-z_]+):\s*$")
WORKFLOW_NAME = re.compile(r"^    name:\s*(\S+)")
# 로컬에서 돌려 PR 템플릿에 체크할 잡이 아닌 것(잡 id): 커버리지를 모아 보내기만 하는 sonar, 매일 실행의 실패 통지,
# 손으로 켜는 유료 모델 평가.
NOT_LOCAL = {"sonar", "nightly_notify", "coach_eval"}


def text_lines(path):
    """코드 블록 밖의 (줄 번호, 줄)."""
    in_fence = False
    with open(path, encoding="utf-8") as fh:
        for number, line in enumerate(fh, 1):
            if FENCE.match(line):
                in_fence = not in_fence
                continue
            if not in_fence:
                yield number, line


def heading_text(raw):
    raw = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", raw)
    return re.sub(r"<[^>]+>", "", raw).strip()


def slug(title):
    return re.sub(r"[^\w\- ]", "", title.lower()).replace(" ", "-")


def plain(text):
    return re.sub(r"\s+", " ", re.sub(r"[`*_]", "", text)).strip()


_targets = {}


def targets_of(path):
    """(앵커 집합, 제목 글자 목록)."""
    if path not in _targets:
        anchors, titles, seen = set(), [], {}
        for _, line in text_lines(path):
            anchors.update(HTML_ANCHOR.findall(line))
            match = HEADING.match(line)
            if match:
                title = heading_text(match.group(1))
                titles.append(plain(title))
                base = slug(title)
                count = seen.get(base, 0)
                anchors.add(base if count == 0 else f"{base}-{count}")
                seen[base] = count + 1
        _targets[path] = (anchors, titles)
    return _targets[path]


def problems_in(root, rel):
    path = os.path.join(root, rel)
    for number, line in text_lines(path):
        scan = INLINE_CODE.sub("", line)
        found = [(m.group(2), m.group(1), scan[m.end():]) for m in LINK.finditer(scan)]
        reference = REFERENCE.match(scan)
        if reference:
            found.append((reference.group(1), "", ""))
        for target, label, after in found:
            if SCHEME.match(target):
                continue
            file_part, _, anchor = target.partition("#")
            file_part, anchor = urllib.parse.unquote(file_part), urllib.parse.unquote(anchor)
            if not file_part:
                dest = path
            elif file_part.startswith("/"):
                dest = os.path.join(root, file_part.lstrip("/"))
            else:
                dest = os.path.normpath(os.path.join(os.path.dirname(path), file_part))
            where = f"{rel}:{number}"
            if not os.path.exists(dest):
                yield f"{where}: 없는 파일: {target}"
                continue
            if not dest.endswith(".md") or not os.path.isfile(dest):
                continue
            anchors, titles = targets_of(dest)
            if anchor:
                if not re.fullmatch(r"L\d+(-L\d+)?", anchor) and anchor not in anchors:
                    yield f"{where}: 없는 앵커: {target}"
                continue
            sections = SECTION.findall(label)
            following = re.match(r"\s*「([^」]+)」", after)
            if following:
                sections.append(following.group(1))
            for section in sections:
                wanted = plain(section)
                if not any(wanted in title for title in titles):
                    yield f"{where}: 없는 절 「{section}」: {target}"


def template_problems(root):
    if not os.path.exists(os.path.join(root, TEMPLATE)):
        return
    with open(os.path.join(root, TEMPLATE), encoding="utf-8") as fh:
        listed = {m.group(1) for m in map(TEMPLATE_JOB.match, fh) if m}
    jobs, in_jobs, job = set(), False, None
    with open(os.path.join(root, WORKFLOW), encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("jobs:"):
                in_jobs = True
            elif in_jobs and WORKFLOW_JOB.match(line):
                job = WORKFLOW_JOB.match(line).group(1)
            elif in_jobs and job and WORKFLOW_NAME.match(line):
                if job not in NOT_LOCAL:
                    jobs.add(WORKFLOW_NAME.match(line).group(1))
                job = None
    for name in sorted(jobs - listed):
        yield f"{TEMPLATE}: {WORKFLOW} 의 잡이 검증 목록에 없다: {name}"
    for name in sorted(listed - jobs):
        yield f"{TEMPLATE}: 검증 목록의 잡이 {WORKFLOW} 에 없다: {name}"


def main():
    root = subprocess.run(
        ["git", "rev-parse", "--show-toplevel"], capture_output=True, text=True, check=True
    ).stdout.strip()
    listed = subprocess.run(
        ["git", "-C", root, "-c", "core.quotePath=false", "ls-files", "-z", "*.md"],
        capture_output=True, text=True, check=True,
    ).stdout.split("\0")
    documents = [rel for rel in listed if rel and not os.path.islink(os.path.join(root, rel))]
    problems = [problem for rel in documents for problem in problems_in(root, rel)]
    problems += template_problems(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"문서 참조 {len(problems)}곳이 깨졌다. 가리키는 대상을 지웠거나 옮겼다면 참조도 고친다.", file=sys.stderr)
        return 1
    print(f"문서 {len(documents)}개의 참조가 모두 살아 있다.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
