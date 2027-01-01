#!/usr/bin/env python3
"""저장소 배치 규칙을 본다. 어느 디렉터리에서 실행해도 된다.

    python3 .github/scripts/repo-rules.py

- 잠금 파일은 루트 pnpm-lock.yaml(JS 워크스페이스)과 apps/mobile/package-lock.json(Expo 앱, npm)만 둔다.
- docs/ 바로 아래에는 정해진 네 문서와 정해진 폴더만 둔다.
- 루트 CLAUDE.md 는 모든 세션이 늘 읽으므로 빈 줄을 포함해 200줄을 넘지 않는다.
- 지침 문서(CLAUDE.md·AGENTS.md)에 `next dev` 가 붙이는 안내 덩어리를 두지 않는다.
- 워크플로와 합성 액션은 바깥 액션을 태그가 아니라 커밋(40자)으로 부르고 버전을 주석에 적는다.
- 이미 합친 DB 마이그레이션(V*.sql)을 지우거나 고치지 않는다. 기준은 MIGRATION_BASE 로 준 커밋이다(ci.yml 은 main 과 갈라진
  커밋을 준다). 없으면 Actions 의 PR 실행은 HEAD^1(합칠 브랜치의 끝), 로컬은 origin/dev 와 갈라진 커밋이다. 로컬에 origin/dev 가 없으면 이 검사만 건너뛴다.

추적하는 파일과 아직 추적하지 않는 새 파일(gitignore 제외)을 함께 본다. 문제가 있으면 `파일: 이유`를 찍고 1로 끝난다.
"""
import os
import re
import subprocess
import sys

LOCKFILES = {"package-lock.json", "npm-shrinkwrap.json", "yarn.lock", "pnpm-lock.yaml", "bun.lock", "bun.lockb"}
ALLOWED_LOCKFILES = {"pnpm-lock.yaml", "apps/mobile/package-lock.json"}
DOCS_FILES = {"PRD.md", "ARCHITECTURE.md", "ADR.md", "BRANCHING-STRATEGY.md"}
DOCS_DIRS = {
    "specs": "기능 스펙, <영역>/<기능>.md",
    "deploy": "배포",
    "agents": "에이전트 작업 규칙",
}
DOCS_DIRS_TEXT = ", ".join(f"docs/{folder}/({purpose})" for folder, purpose in DOCS_DIRS.items())
ROOT_INSTRUCTIONS = "CLAUDE.md"
ROOT_INSTRUCTIONS_MAX_LINES = 200
INSTRUCTION_FILES = {"CLAUDE.md", "AGENTS.md"}
NEXT_AGENT_BLOCK = "<!-- BEGIN:nextjs-agent-"
PINNED_ACTION = re.compile(r"\S+@[0-9a-f]{40} +# v\d")
MIGRATIONS = "apps/api/src/main/resources/db/migration/"


def problems_in(root, files):
    for rel in files:
        if os.path.basename(rel) in LOCKFILES and rel not in ALLOWED_LOCKFILES:
            yield (
                f"{rel}: 둘 수 없는 잠금 파일이다. JS 는 루트에서 pnpm 으로(pnpm-lock.yaml), "
                "apps/mobile 만 npm 으로(apps/mobile/package-lock.json) 관리한다."
            )
        parts = rel.split("/")
        if parts[0] == "docs" and len(parts) == 2 and parts[1] not in DOCS_FILES:
            yield (
                f"{rel}: docs/ 바로 아래에는 {', '.join(sorted(DOCS_FILES))} 만 둔다. 다른 문서는 {DOCS_DIRS_TEXT}에, "
                "앱 하나의 문서는 그 앱 디렉터리에 두고, 끝난 계획은 지우고 git 이력에 맡긴다."
            )
        if parts[0] == "docs" and len(parts) > 2 and parts[1] not in DOCS_DIRS:
            yield f"{rel}: docs/{parts[1]}/ 는 정해진 폴더가 아니다. {DOCS_DIRS_TEXT} 가운데 맞는 곳에 둔다."
        path = os.path.join(root, rel)
        if parts[-1] in INSTRUCTION_FILES and not os.path.islink(path) and os.path.isfile(path):
            with open(path, encoding="utf-8") as fh:
                if NEXT_AGENT_BLOCK in fh.read():
                    yield (
                        f"{rel}: `next dev` 가 붙인 안내 덩어리(<!-- BEGIN:nextjs-agent-...)가 있다. 덩어리를 지우고 "
                        "그 앱 next.config 의 agentRules: false 를 확인한다."
                    )
        if parts[0] == ".github" and rel.endswith((".yml", ".yaml")) and os.path.isfile(path):
            with open(path, encoding="utf-8") as fh:
                for number, line in enumerate(fh, 1):
                    used = re.match(r"\s*(?:- +)?uses: *(.+)", line)
                    if used and not used[1].startswith("./") and not PINNED_ACTION.match(used[1]):
                        yield (
                            f"{rel}:{number}: 바깥 액션을 커밋으로 고정하지 않았다({used[1].strip()}). 태그는 남이 옮길 수 있다. "
                            "`gh api repos/<저장소>/commits/<버전 태그> --jq .sha`의 40자를 쓰고 `# v1.2.3` 주석을 붙인다."
                        )
    path = os.path.join(root, ROOT_INSTRUCTIONS)
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as fh:
            lines = sum(1 for _ in fh)
        if lines > ROOT_INSTRUCTIONS_MAX_LINES:
            yield (
                f"{ROOT_INSTRUCTIONS}: {lines}줄이다. {ROOT_INSTRUCTIONS_MAX_LINES}줄 이하로 줄인다. "
                "한 앱에만 해당하는 문장은 apps/<app>/CLAUDE.md 로, 검사가 막는 문장은 지운다."
            )


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True, text=True)


def migration_problems(root):
    in_ci = os.environ.get("GITHUB_ACTIONS") == "true"
    given = os.environ.get("MIGRATION_BASE")
    if given or in_ci:
        base = git(root, "rev-parse", "--verify", "-q", f"{given or 'HEAD^1'}^{{commit}}")
    else:
        base = git(root, "merge-base", "origin/dev", "HEAD")
    if base.returncode != 0:
        if given or in_ci:
            yield f"{given or 'HEAD^1'}: 기준 커밋이 없어 마이그레이션을 견주지 못했다. 잡의 checkout 을 fetch-depth: 2 로 받는다."
        return
    changed = git(root, "diff", "--name-status", "--no-renames", "--diff-filter=a", base.stdout.strip(), "--", MIGRATIONS + "V*.sql")
    changed.check_returncode()
    for line in changed.stdout.splitlines():
        status, rel = line.split("\t")
        yield (
            f"{rel}: 이미 합친 마이그레이션을 {'지웠다' if status == 'D' else '고쳤다'}. 적용한 DB 에서 새 api 가 뜨지 못한다. "
            "파일을 되살리고, 스키마를 되돌리거나 고칠 것은 새 번호로 쓴다(docs/BRANCHING-STRATEGY.md 「운영 롤백」)."
        )


def main():
    root = subprocess.run(
        ["git", "rev-parse", "--show-toplevel"], capture_output=True, text=True, check=True
    ).stdout.strip()
    listed = subprocess.run(
        ["git", "-C", root, "-c", "core.quotePath=false", "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
        capture_output=True, text=True, check=True,
    ).stdout.split("\0")
    files = sorted({rel for rel in listed if rel and os.path.lexists(os.path.join(root, rel))})
    problems = [*problems_in(root, files), *migration_problems(root)]
    for problem in problems:
        print(problem)
    if problems:
        print(f"저장소 배치 규칙 {len(problems)}곳을 어겼다.", file=sys.stderr)
        return 1
    print(f"파일 {len(files)}개가 저장소 배치 규칙을 지킨다.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
