#!/usr/bin/env python3
"""추적하는 파일의 저장소 안 문서 참조가 살아 있는지 본다. 어느 디렉터리에서 실행해도 된다.

    python3 .github/scripts/doc-refs.py

Markdown 문서의 링크:
- 상대 링크가 가리키는 파일·디렉터리가 있다.
- `#앵커`가 대상 문서의 제목(GitHub 규칙으로 만든 앵커)이나 `<a id>`에 있다.
- 앵커 없는 링크 바로 뒤나 링크 글자 안의 「절 이름」이 대상 문서의 제목에 있다.

모든 추적 파일(코드·SQL·설정·문서)의 번호 인용:
- `CONTRACT §5-1`·`DEPLOY-HOME.md §7`·`ANALYTICS.md §1(7)` 의 번호가 그 문서의 번호 붙은 제목(`### 5-1. …`)으로 풀린다.
  `§5-3-1`·`§5-3 ①`·`§6 #13`·`§1(7)` 은 그 절 안의 번호 항목(`1.`·`**①**`·표 첫 칸·`### (7)`)이다. 문서 이름 없이 쓴
  `§N` 은 같은 줄에서 가장 가까이 앞선 문서 이름을 따르고, 없으면 그 문서 안에서는 자기 자신, Markdown 이 아닌 파일에서는 앞
  줄들에 마지막으로 나온 문서 이름을 따른다. `§` 바로 앞이 다른 문서 이름(`PRD §2`·`docs/PRD.md §2`)이거나 점 번호
  (`§12.3`·`§5-3.1`)면 다른 문서의 번호라 보지 않는다. 지운 번호는 그 문서의 「지운 번호」 단락에만 적는다.
- `ADR-NNN`·`ADR-AI-NNN` 이 docs/ADR.md 의 제목에 있다. ADR.md 「옮긴 결정」 단락에만 있는 번호(팀 위키로 옮겼거나 지운 것)는
  그 단락 밖에서 인용하지 않는다.
- 「지운 번호」·「옮긴 결정」 단락에 링크 밖으로 적은 번호(`§9~§12`·`ADR-003`)는 그 문서의 제목으로 다시 쓰지 않는다. 그 단락에서
  살아 있는 번호를 가리킬 때는 링크(`[§5](#5-…)`)로 쓴다.
- Markdown 이 아닌 파일의 `<경로>.md 「절 이름」` 이 그 문서의 제목에 있다(경로는 추적하는 .md 하나로 좁혀질 때만 본다).
- Grafana 알림의 확인 절차 링크(`cloud.json` 의 runbook_url + `#<rules.json 의 dashboard>`)가 가리키는 앵커가 있다.

파일·제목·번호를 지우거나 옮기거나 더하면서 가리키던 곳을 고치지 않는 실수를 막는다. 지운 절·ADR 번호는 비워 두고 다시 쓰지
않는다. 링크 검사는 코드 블록과 인라인 코드 안의 링크, 바깥 주소(`https:` 등), 심볼릭 링크(AGENTS.md)를 보지 않는다. 문제가
있으면 `파일:줄: 이유: 대상`을 찍고 1로 끝난다.
"""
import json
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

# 번호로 인용하는 문서와 그 인용의 모양.
NUMBERED = {"CONTRACT": "apps/api/CONTRACT.md", "DEPLOY-HOME": "docs/deploy/DEPLOY-HOME.md", "ANALYTICS": "apps/web/ANALYTICS.md"}
DOC_NAME = re.compile(r"(?<![A-Za-z0-9_-])(CONTRACT|DEPLOY-HOME|ANALYTICS)(?:\.md)?(?![A-Za-z0-9_])")
CIRCLED = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳"
# 번호 뒤에 숫자·`-숫자`·`.숫자`가 이어지면(`§12.3`·`§5-10.2`) 되짚어 앞부분(`§1`·`§5-1`)만 읽지 않고 버린다.
NUMBER_REF = re.compile(rf"§ ?(\d+(?:-\d+)*)(?![-.]?\d)(?: ?#(\d+)|\((\d+)\)|((?: ?[{CIRCLED}])+))?")
RANGE = re.compile(r"§ ?(\d+) ?~ ?§ ?(\d+)(?![-.]?\d)")
# `§` 바로 앞에 붙은 문서 이름(`PRD §2`·`docs/PRD.md §2`·`[PRD](docs/PRD.md) §2`). 대문자 이름이나 .md 경로만 본다.
OTHER_DOC = re.compile(r"(?<![A-Za-z0-9_./-])([A-Z][A-Z0-9_-]+|[A-Za-z0-9_./-]+\.md)`?\)? ?$")
NUMBERED_TITLE = re.compile(r"^(\d+(?:-\d+)*)\.\s")
PAREN_HEADING = re.compile(r"^#{1,6}\s+\((\d+)\)")
ITEMS = [re.compile(r"^(\d+)\.\s"), re.compile(r"^\|\s*(\d+)\s*\|"), PAREN_HEADING,
         re.compile(rf"^\s*(?:[-*]\s+)?(?:\*\*)?([{CIRCLED}])")]
ADR_DOC = "docs/ADR.md"
ADR_REF = re.compile(r"(?<![A-Za-z0-9-])ADR-(?:AI-)?\d{3}(?!\d)")
# 지우거나 옮긴 번호를 적는 단락의 머리. 이 단락의 줄은 인용 검사에서 뺀다.
RETIRED = {ADR_DOC: "**옮긴 결정.**", **{path: "**지운 번호.**" for path in NUMBERED.values()}}
PATH_SECTION = re.compile(r"([A-Za-z0-9_.][A-Za-z0-9_./-]*\.md)`?\)? ?「([^」]+)」")
RUNBOOK = ("deploy/monitoring/cloud/cloud.json", "deploy/monitoring/cloud/rules.json")
# 인용 모양을 설명하거나 끊긴 인용을 일부러 담은 이 검사와 그 테스트는 인용 검사에서 뺀다.
SELF = {".github/scripts/doc-refs.py", ".github/scripts/doc-refs-test.sh"}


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


_numbered = {}


def numbered_sections(path):
    """{절 번호: 그 절 안의 항목 번호 집합}. `### 5-3. …` 는 "5-3", 항목은 가장 안쪽의 번호 붙은 절에 센다."""
    if path not in _numbered:
        sections, open_ = {}, []
        for _, line in text_lines(path):
            match = HEADING.match(line)
            if match and not PAREN_HEADING.match(line):
                level = len(line) - len(line.lstrip("#"))
                open_ = [(lv, key) for lv, key in open_ if lv < level]
                number = NUMBERED_TITLE.match(heading_text(match.group(1)))
                if number:
                    sections.setdefault(number.group(1), set())
                    open_.append((level, number.group(1)))
                continue
            for pattern in ITEMS:
                item = pattern.match(line)
                if item:
                    value = item.group(1)
                    value = CIRCLED.index(value) + 1 if value in CIRCLED else int(value)
                    if open_:
                        sections[open_[-1][1]].add(value)
                    break
        _numbered[path] = sections
    return _numbered[path]


def number_problem(root, doc, match):
    """`§…` 인용 하나가 풀리지 않으면 그 이유."""
    path = os.path.join(root, NUMBERED[doc])
    if not os.path.isfile(path):
        return f"없는 문서: {doc}"
    sections = numbered_sections(path)
    number, row, paren, circled = match.groups()
    items = [int(row or paren)] if row or paren else [CIRCLED.index(c) + 1 for c in circled or "" if c != " "]
    key = number
    if not items and number not in sections and number.count("-") >= 2:
        key, last = number.rsplit("-", 1)
        items = [int(last)]
    if key not in sections or any(item not in sections[key] for item in items):
        return f"없는 절: {doc} {match.group(0).strip()}"
    return None


def retired_lines(root, rel):
    """rel 의 「옮긴 결정」·「지운 번호」 단락(머리부터 빈 줄 앞까지)의 {줄 번호: 줄}."""
    path = os.path.join(root, rel)
    block, inside = {}, False
    if rel in RETIRED and os.path.isfile(path):
        for number, line in text_lines(path):
            inside = (inside and bool(line.strip())) or RETIRED[rel] in line
            if inside:
                block[number] = line
    return block


def retired_numbers(root, rel):
    """rel 의 「옮긴 결정」·「지운 번호」 단락에 링크 밖으로 적은 번호. ADR.md 는 `ADR-…`, 번호 문서는 `5-3` 꼴이다."""
    text = " ".join(LINK.sub("", line) for line in retired_lines(root, rel).values())
    if rel == ADR_DOC:
        return set(ADR_REF.findall(text))
    numbers = {ref.group(1) for ref in NUMBER_REF.finditer(text)}
    for first, last in RANGE.findall(text):
        numbers.update(str(value) for value in range(int(first), int(last) + 1))
    return numbers


def title_numbers(path, rel):
    """rel 의 (줄 번호, 제목 번호). ADR.md 는 `### ADR-010: …` 의 ADR 번호, 번호 문서는 `### 5-3. …` 의 번호."""
    for number, line in text_lines(path):
        match = HEADING.match(line)
        if match:
            title = heading_text(match.group(1))
            if rel == ADR_DOC:
                for adr in ADR_REF.findall(title.split(":")[0]):
                    yield number, adr
            elif numbered := NUMBERED_TITLE.match(title):
                yield number, numbered.group(1)


def adr_index(root):
    """(제목에 있는 ADR 번호, 「옮긴 결정」 단락에만 있는 번호). ADR.md 가 없으면 None."""
    path = os.path.join(root, ADR_DOC)
    if not os.path.isfile(path):
        return None
    titles = {adr for _, adr in title_numbers(path, ADR_DOC)}
    return titles, retired_numbers(root, ADR_DOC) - titles


def reused_titles(root):
    """「지운 번호」·「옮긴 결정」 단락에 적은 번호를 다시 쓴 제목."""
    for rel, head in RETIRED.items():
        retired = retired_numbers(root, rel)
        if not retired:
            continue
        name = next((doc for doc, path in NUMBERED.items() if path == rel), None)
        for number, value in title_numbers(os.path.join(root, rel), rel):
            if value in retired:
                label = f"{name} §{value}" if name else value
                yield (f"{rel}:{number}: 지운 번호를 다시 쓴 제목: {label} "
                       f"(「{head.strip('*.')}」 단락에서 살아 있는 번호를 가리키려면 링크로 쓴다)")


_texts = {}


def doc_text(path):
    """서식 기호를 뺀 문서 전체 글자. 코드 속 「이름」은 제목뿐 아니라 굵은 낱말·목록 머리도 가리킨다."""
    if path not in _texts:
        with open(path, encoding="utf-8") as fh:
            _texts[path] = plain(fh.read())
    return _texts[path]


def md_by_tail(documents, mention):
    """글자로 적은 .md 경로가 가리키는 추적 문서. 하나로 좁혀지지 않으면 None."""
    tail = re.sub(r"^(?:\.\.?/)+", "", mention)
    found = [doc for doc in documents if doc == tail or doc.endswith("/" + tail)]
    return found[0] if len(found) == 1 else None


def citation_problems(root, rel, documents, adrs):
    """번호·「절」 인용 검사. Markdown 링크 검사(problems_in)와 따로 모든 추적 파일을 본다."""
    skip = retired_lines(root, rel)
    try:
        with open(os.path.join(root, rel), encoding="utf-8") as fh:
            lines = fh.read().split("\n")
    except (UnicodeDecodeError, IsADirectoryError):
        return
    is_md = rel.endswith(".md")
    own = next((doc for doc, path in NUMBERED.items() if path == rel), None)
    carried = None
    for number, line in enumerate(lines, 1):
        where = f"{rel}:{number}"
        if number in skip:
            continue
        if "§" in line:
            # (위치, 문서). 번호로 인용하지 않는 다른 문서의 이름은 None 이라 그 뒤의 번호를 보지 않는다.
            marks = [(name.start(), name.group(1)) for name in DOC_NAME.finditer(line)]
            for ref in NUMBER_REF.finditer(line):
                other = OTHER_DOC.search(line[:ref.start()])
                if other and not DOC_NAME.fullmatch(other.group(1).rsplit("/", 1)[-1]):
                    marks.append((other.start(), None))
                before = [doc for at, doc in sorted(marks, key=lambda mark: mark[0]) if at < ref.start()]
                doc = before[-1] if before else own or (None if is_md else carried)
                problem = doc and number_problem(root, doc, ref)
                if problem:
                    yield f"{where}: {problem}"
            if marks:
                carried = max(marks, key=lambda mark: mark[0])[1]
        elif not is_md:
            names = DOC_NAME.findall(line)
            carried = names[-1] if names else carried
        if adrs is not None and "ADR-" in line:
            titles, retired = adrs
            for adr in ADR_REF.findall(line):
                if adr in retired:
                    yield f"{where}: 옮긴 ADR: {adr}"
                elif adr not in titles:
                    yield f"{where}: 없는 ADR: {adr}"
        if not is_md and "「" in line:
            for mention, section in PATH_SECTION.findall(line):
                target = md_by_tail(documents, mention)
                if target and plain(section) not in doc_text(os.path.join(root, target)):
                    yield f"{where}: 없는 절 「{section}」: {mention}"


def runbook_problems(root):
    """Grafana 알림의 확인 절차 링크(runbook_url#dashboard)가 가리키는 앵커."""
    config, rules = (os.path.join(root, path) for path in RUNBOOK)
    if not (os.path.isfile(config) and os.path.isfile(rules)):
        return
    with open(config, encoding="utf-8") as fh:
        url = json.load(fh)["runbook_url"]
    doc = os.path.join(root, url.split("/blob/", 1)[1].split("/", 1)[1])
    with open(rules, encoding="utf-8") as fh:
        dashboards = sorted({rule["dashboard"] for rule in json.load(fh)})
    anchors = targets_of(doc)[0] if os.path.isfile(doc) else set()
    for dashboard in dashboards:
        if dashboard not in anchors:
            yield f"{RUNBOOK[1]}: 없는 앵커: {url}#{dashboard}"


def main():
    root = subprocess.run(
        ["git", "rev-parse", "--show-toplevel"], capture_output=True, text=True, check=True
    ).stdout.strip()
    listed = subprocess.run(
        ["git", "-C", root, "-c", "core.quotePath=false", "ls-files", "-z"],
        capture_output=True, text=True, check=True,
    ).stdout.split("\0")
    # 작업 트리에서 지웠지만 아직 스테이징하지 않은 파일은 ls-files 에 남으므로 뺀다.
    tracked = [rel for rel in listed if rel and os.path.isfile(os.path.join(root, rel))
               and not os.path.islink(os.path.join(root, rel))]
    documents = [rel for rel in tracked if rel.endswith(".md")]
    adrs = adr_index(root)
    problems = [problem for rel in documents for problem in problems_in(root, rel)]
    problems += [problem for rel in tracked if rel not in SELF
                 for problem in citation_problems(root, rel, documents, adrs)]
    problems += list(reused_titles(root))
    problems += list(runbook_problems(root))
    for problem in problems:
        print(problem)
    if problems:
        print(f"문서 참조 {len(problems)}곳이 깨졌다. 가리키는 대상을 지웠거나 옮겼다면 참조도 고친다. 지운 절·ADR 번호는 비워 두고 다시 쓰지 않는다.", file=sys.stderr)
        return 1
    print(f"파일 {len(tracked)}개(문서 {len(documents)}개)의 참조가 모두 살아 있다.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
