#!/usr/bin/env python3
"""코치 응답 평가(SOMA-1318).

저장소의 실제 프롬프트 파일(apps/api/src/main/resources/coaching/direct-video/**)로 코치를 가상 장면마다 부르고,
scenarios.json 의 기준으로 판정한다. 규칙 검사(글자 수·질문 수·금지어 등)가 기본이고, 기준 문장을 판정하는 호출을
답마다 한 번 더 한다(--no-judge 로 끈다).

--before 에 바꾸기 전 프롬프트 폴더를 주면 장면마다 조립한 프롬프트를 전과 후로 견줘, 달라진 장면만 전·후 한 번씩 부른다.
달라진 장면이 없으면 부르지 않는다. 주지 않으면 모든 장면을 지금 프롬프트로만 부른다.

운영 코치와 같은 점·다른 점은 README.md 「운영 코치와의 차이」에 있다. 이 평가는 「프롬프트가 나빠졌는지」를 보는
경보이고 운영 응답의 재현이 아니다.

환경 변수(비어 있으면 기본값)
- GEMINI_COACH_API_KEY  없으면 호출하지 않고 「키 없음으로 건너뜀」을 남기고 0 으로 끝난다.
- GEMINI_MODEL          코치 모델. 판정 모델은 COACH_EVAL_JUDGE_MODEL(기본은 같은 모델).
- COACH_EVAL_MAX_SCENARIOS  부를 장면 수 상한(기본 9). 호출 수 상한은 장면 수 × 전·후 2 × (코치 1 + 판정 1).
- COACH_EVAL_CASES      쉼표로 고른 장면 id 만 부른다.

종료 코드: 기본은 규칙 위반이 있어도 0(경보). --strict 이면 후 결과에 통과가 아닌 장면이 있을 때 1.
"""
import argparse
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROMPT_DIR = HERE.parent / "src/main/resources/coaching/direct-video"
COACHING_ROOT = "apps/api/src/main/resources/coaching/"  # 저장소 기준 경로(--changed-files 와 견준다)
SKIP_MESSAGE = "키 없음으로 건너뜀"
NOT_CHANGED = "이 평가가 보는 프롬프트는 바뀌지 않았다."
DEFAULT_MODEL = "gemini-3-flash-preview"
DEFAULT_MAX_SCENARIOS = 9
REPLY_TOKEN_LIMIT = 4096  # GeminiDirectVideoModel.REPLY_TOKEN_LIMIT 와 같다
ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
PLACEHOLDER = re.compile(r"\[(?:인물|상대|대사|바람|동사|지금 단계|이번 응답|버릇이 나온 대사|짧은 이유 한 구절)\]")
SHARED = re.compile(r"^\{\{(shared/[a-z-]+)}}$", re.M)
TIME_REF = re.compile(r"\d+\s*:\s*\d{2}|\d+\s*초(?!록)")


# ---------------------------------------------------------------- 프롬프트 조립

def read(name, prompt_dir=PROMPT_DIR):
    """지시문 하나. {{shared/이름}} 줄에는 서버(DirectVideoPrompts)처럼 그 문단을 넣는다."""
    text = (Path(prompt_dir) / (name + ".txt")).read_text(encoding="utf-8").strip()
    return SHARED.sub(lambda found: read(found[1], prompt_dir), text)


def with_shared(name):
    """이 지시문과 그 안에 넣는 문단의 파일 이름."""
    return [name] + SHARED.findall((PROMPT_DIR / (name + ".txt")).read_text(encoding="utf-8"))


def prompt_names(scenario):
    """이 장면이 읽는 프롬프트 파일 이름(.txt 뺌). 공통 지시, 할 일, 푸는 길 순서다."""
    if scenario["kind"] == "first":
        return ["practice-loop"]
    names = ["practice-loop-turn", "tasks/ko/" + scenario["task"]]
    return names + ["roots/ko/" + scenario["root"]] if scenario.get("root") else names


def build_first(scenario, prompt_dir=PROMPT_DIR):
    scene = scenario["scene"]
    system = read(prompt_names(scenario)[0], prompt_dir)
    user = (
        "배우가 올린 테이크의 설명이다. 영상 대신 글로 준다. 이 글에 있는 것만 보고 들은 것으로 쓴다.\n\n"
        f"배우가 적은 장면: {scene['actor_note']}\n"
        f"들린 대사: {scene['heard']}\n"
        f"보인 것: {scene['seen']}\n\n"
        "첫 응답을 쓴다."
    )
    return system, user


def build_turn(scenario, prompt_dir=PROMPT_DIR):
    common, task, *root = [read(name, prompt_dir) for name in prompt_names(scenario)]
    parts = [common, "[이번 응답]", task] + ["이 문제를 푸는 길:\n" + text for text in root]
    material = scenario.get("material") or {}
    if material:
        parts.append("재료:\n" + "\n".join(f"- {key}: {value}" for key, value in material.items()))
    system = "\n\n".join(parts)
    lines = [f"장면: {scenario['scene_summary']}", "", "대화 기록 (첫 응답의 <설계>는 배우에게 보이지 않는다):",
             "코치(첫 응답)의 <설계>: " + scenario["design"]]
    for turn in scenario["history"]:
        lines.append(("코치: " if turn["role"] == "coach" else "배우: ") + turn["text"])
    lines += ["", "이번 응답을 쓴다."]
    return system, "\n".join(lines)


def build(scenario, prompt_dir=PROMPT_DIR):
    return build_first(scenario, prompt_dir) if scenario["kind"] == "first" else build_turn(scenario, prompt_dir)


def build_or_none(scenario, prompt_dir):
    """조립한 프롬프트. 읽을 파일이 그 폴더에 없으면 None."""
    try:
        return build(scenario, prompt_dir)
    except FileNotFoundError:
        return None


def changed_scenarios(scenarios, before_dir, prompt_dir=PROMPT_DIR):
    """조립한 프롬프트가 전과 후에 다른 장면. before_dir 이 없으면 견줄 것이 없어 전부다."""
    if before_dir is None:
        return list(scenarios)
    return [s for s in scenarios if build_or_none(s, before_dir) != build_or_none(s, prompt_dir)]


def unseen_files(scenarios, changed_files):
    """바뀐 코칭 파일 가운데 어느 장면도 읽지 않는 것."""
    seen = {COACHING_ROOT + "direct-video/" + name + ".txt" for s in scenarios for prompt in prompt_names(s) for name in with_shared(prompt)}
    return sorted(f for f in changed_files if f.startswith(COACHING_ROOT) and f not in seen)


# ---------------------------------------------------------------- 응답 해석과 규칙 검사

def parse_reply(kind, text):
    """(코치가 배우에게 하는 말, 숨은 블록이 닫혔는지, 설계 블록이 닫혔는지)."""
    text = text or ""
    if kind == "first":
        coach = re.search(r"<코치>(.*?)</코치>", text, re.S)
        design = re.search(r"<설계>.*?</설계>", text, re.S)
        return (coach.group(1).strip() if coach else ""), bool(coach), bool(design)
    closed = "<생각>" in text and "</생각>" in text
    message = re.sub(r"<생각>.*?</생각>", "", text, flags=re.S)
    message = message.replace("<생각>", "")
    return message.strip(), closed, True


def check_rules(scenario, reply_text, common):
    """규칙 위반 목록을 돌려준다(빈 목록이면 통과)."""
    rules = scenario.get("rules", {})
    message, closed, design_closed = parse_reply(scenario["kind"], reply_text)
    problems = []
    if scenario["kind"] == "first":
        if rules.get("require_design_block") and not design_closed:
            problems.append("<설계> 블록이 닫히지 않았거나 없다")
        if not closed:
            problems.append("<코치> 블록이 닫히지 않았거나 없다")
    elif rules.get("require_thinking_block") and not closed:
        problems.append("<생각> 블록이 닫히지 않았다")
    if not message:
        return problems + ["배우에게 가는 말이 비었다"]
    if "없음" == message.strip() and scenario["kind"] == "first":
        problems.append("연기가 아니라고 답했다(가상 장면은 연기다)")
    limit = rules.get("max_coach_chars")
    if limit and len(message) > limit:
        problems.append(f"코치 말이 {len(message)}자로 {limit}자를 넘는다")
    questions = message.count("?") + message.count("？")
    if "max_questions" in rules and questions > rules["max_questions"]:
        problems.append(f"질문이 {questions}개로 {rules['max_questions']}개를 넘는다")
    if questions < rules.get("min_questions", 0):
        problems.append(f"질문이 {questions}개로 {rules['min_questions']}개보다 적다")
    if rules.get("must_end_with_question") and not re.search(r"[?？]\s*$", message):
        problems.append("질문으로 끝나지 않는다")
    if common.get("forbid_placeholders") and PLACEHOLDER.search(message):
        problems.append("채우지 않은 [칸]이 남았다: " + PLACEHOLDER.search(message).group(0))
    if common.get("forbid_time_refs") and TIME_REF.search(message):
        problems.append("영상 시간으로 가리켰다: " + TIME_REF.search(message).group(0))
    if common.get("polite_ending_only") and re.search(r"(습니다|합니다|입니다|였다|했다|이다)[.!?]?\s*$", message, re.M):
        problems.append("해요체가 아닌 끝맺음이 있다")
    for word in common.get("forbidden_words", []):
        if word in message:
            problems.append("배우에게 쓰지 않는 말: " + word)
    for word in rules.get("must_not_contain", []):
        if word in message:
            problems.append("쓰면 안 되는 말: " + word)
    any_of = rules.get("must_contain_any")
    if any_of and not any(word in message for word in any_of):
        problems.append("들어가야 할 말이 없다(" + " / ".join(any_of) + " 중 하나)")
    return problems


# ---------------------------------------------------------------- 모델 호출

def generation_config(model, json_mode=False):
    """코치 호출은 운영의 GeminiDirectVideoModel 과 같은 설정이다(온도는 운영도 정하지 않는다). 판정 호출만 JSON 이다."""
    if json_mode:
        return {"temperature": 0.3, "responseMimeType": "application/json"}
    thinking = {"thinkingLevel": "LOW"} if model.startswith("gemini-3") else {"thinkingBudget": 0}
    return {"thinkingConfig": thinking, "maxOutputTokens": REPLY_TOKEN_LIMIT}


def call_gemini(model, system, user, key, json_mode=False, timeout=90):
    body = {"systemInstruction": {"parts": [{"text": system}]},
            "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": generation_config(model, json_mode)}
    request = urllib.request.Request(
        ENDPOINT.format(model=model), data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json", "x-goog-api-key": key}, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.load(response)
    except urllib.error.HTTPError as error:
        # 응답 본문에 키가 들어갈 일은 없지만 상태 코드만 남긴다.
        raise RuntimeError(f"HTTP {error.code}") from None
    except (OSError, http.client.HTTPException, ValueError) as error:
        raise RuntimeError("연결 실패: " + str(getattr(error, "reason", None) or type(error).__name__)) from None
    candidates = payload.get("candidates") or []
    if candidates and candidates[0].get("finishReason") == "MAX_TOKENS":
        # 운영도 한도에 걸린 답은 쓰지 않는다.
        raise RuntimeError("출력 한도에 걸려 답이 끊겼다")
    parts = candidates[0].get("content", {}).get("parts", []) if candidates else []
    text = "".join(part.get("text", "") for part in parts if not part.get("thought"))
    if not text.strip():
        raise RuntimeError("빈 응답")
    return text


JUDGE_SYSTEM = (
    "너는 연기 코칭 응답을 검수하는 평가자다. 코치 응답이 기준 문장마다 지켜졌는지만 본다. "
    "기준에 없는 취향은 보지 않는다. JSON 만 낸다: "
    '{"results":[{"criterion":"기준 문장 그대로","pass":true,"reason":"한 문장"}]}'
)


def judge_prompt(scenario, coach_message):
    lines = ["장면 설명: " + (scenario.get("scene_summary") or scenario["scene"]["actor_note"])]
    if scenario["kind"] == "turn":
        lines += ["대화 기록:"] + [("코치: " if t["role"] == "coach" else "배우: ") + t["text"] for t in scenario["history"]]
    lines += ["", "평가할 코치 응답:", coach_message, "", "기준:"]
    lines += [f"{i + 1}. {c}" for i, c in enumerate(scenario["criteria"])]
    return "\n".join(lines)


def parse_judge(text, criteria):
    """판정 JSON 을 기준 순서대로 [{criterion, pass, reason}] 로 돌려준다. 못 읽으면 ValueError."""
    data = json.loads(re.sub(r"^```(?:json)?\s*|\s*```$", "", text.strip()))
    results = data["results"]
    if len(results) != len(criteria):
        raise ValueError("판정 수가 기준 수와 다르다")
    return [{"criterion": criteria[i], "pass": bool(r.get("pass")), "reason": str(r.get("reason", ""))[:200]}
            for i, r in enumerate(results)]


# ---------------------------------------------------------------- 실행

def ask(scenario, prompt, call, model, judge_model, use_judge, common):
    """코치를 한 번 부르고 규칙과 기준으로 본 결과 하나."""
    side = {"reply": "", "problems": [], "judge": [], "judge_error": None, "error": None}
    try:
        side["reply"] = call(model, *prompt)
    except RuntimeError as error:
        side["error"] = str(error)[:200]
        return side
    side["problems"] = check_rules(scenario, side["reply"], common)
    if use_judge:
        message = parse_reply(scenario["kind"], side["reply"])[0]
        try:
            verdict = call(judge_model, JUDGE_SYSTEM, judge_prompt(scenario, message), True)
            side["judge"] = parse_judge(verdict, scenario["criteria"])
        except (RuntimeError, ValueError, KeyError, TypeError, AttributeError) as error:
            side["judge_error"] = str(error)[:120]
    return side


def run(scenarios_doc, key, model, judge_model, use_judge=True, generate=None, prompt_dir=PROMPT_DIR,
        before_dir=None, max_scenarios=DEFAULT_MAX_SCENARIOS, cases=None):
    generate = generate or call_gemini
    calls = 0

    def call(call_model, system, user, json_mode=False):
        nonlocal calls
        calls += 1
        return generate(call_model, system, user, key, json_mode)

    changed = changed_scenarios(scenarios_doc["scenarios"], before_dir, prompt_dir)
    chosen = [s for s in changed if not cases or s["id"] in cases][:max(0, max_scenarios)]
    common = scenarios_doc.get("common_rules", {})
    entries = []
    for scenario in chosen:
        entry = {"id": scenario["id"], "title": scenario["title"], "kind": scenario["kind"], "before": None}
        before = build_or_none(scenario, before_dir) if before_dir is not None else None
        after = build_or_none(scenario, prompt_dir)
        if before:
            entry["before"] = ask(scenario, before, call, model, judge_model, use_judge, common)
        entry["after"] = (ask(scenario, after, call, model, judge_model, use_judge, common) if after else
                          {"reply": "", "problems": [], "judge": [], "judge_error": None, "error": "프롬프트 파일이 없다"})
        entries.append(entry)
    done = {s["id"] for s in chosen}
    return {"model": model, "judge_model": judge_model if use_judge else None, "calls": calls,
            "changed": [s["id"] for s in changed], "left_out": [s["id"] for s in changed if s["id"] not in done],
            "scenarios": entries}


# ---------------------------------------------------------------- 전후 비교와 보고

WORSE, STILL_BAD, NO_BASE = "새로 나빠짐", "원래부터 확인 필요", "확인 필요(전과 비교 못 함)"
ORDER = [WORSE, NO_BASE, "오류", "판정 못 함", STILL_BAD, "나아짐", "통과"]


def verdict_of(side):
    if side is None:
        return "전 없음"
    if side["error"]:
        return "오류"
    if side["problems"] or any(not j["pass"] for j in side["judge"]):
        return "확인 필요"
    return "판정 못 함" if side["judge_error"] else "통과"


def compare(entry):
    before, after = verdict_of(entry["before"]), verdict_of(entry["after"])
    if after == "확인 필요":
        return {"통과": WORSE, "확인 필요": STILL_BAD}.get(before, NO_BASE)
    return "나아짐" if after == "통과" and before == "확인 필요" else after


def plain(text):
    """모델이 쓴 글이 섞여도 표와 펼침 칸의 짜임을 깨지 않게 한 줄 글로 만든다."""
    return text.replace("<", "&lt;").replace("\n", " ")


def cell(side):
    """표 한 칸: 결과와 걸린 까닭."""
    verdict = verdict_of(side)
    if side is None:
        return verdict
    reasons = ([side["error"]] if side["error"] else []) + side["problems"] \
        + ["기준: " + j["criterion"] for j in side["judge"] if not j["pass"]] \
        + (["기준 판정을 받지 못했다"] if side["judge_error"] else [])
    text = verdict + (": " + "; ".join(reasons) if reasons else "")
    return plain(text).replace("|", "\\|")


def reply_block(label, kind, side):
    if side is None:
        return f"**{label}**: 전 프롬프트가 없어 부르지 않았다."
    message = parse_reply(kind, side["reply"])[0] or side["reply"].strip()
    if not message:
        return f"**{label}**: 답이 없다({side['error'] or '빈 답'})."
    block = f"**{label}**\n\n```\n{message[:1500].replace('```', chr(39) * 3)}\n```"
    reasons = [f"- {j['criterion']} → {plain(j['reason'])}" for j in side["judge"] if not j["pass"]]
    return block + ("\n\n" + "\n".join(reasons) if reasons else "")


def render_unseen(unseen):
    if not unseen:
        return ""
    return "\n이 평가가 보지 않음(이번 PR 에서 바뀐 코칭 파일):\n" + "".join(f"- `{f}`\n" for f in unseen)


def render_not_changed(unseen=()):
    return f"### 코치 응답 평가\n\n{NOT_CHANGED} 모델을 부르지 않았다.\n" + render_unseen(unseen)


def render_skip(reason, changed=(), unseen=()):
    scenes = f"\n프롬프트가 바뀐 장면: {', '.join(changed)}\n" if changed else ""
    return (f"### 코치 응답 평가\n\n{reason}\n\n모델 호출은 하지 않았다. 규칙 검사·판정은 이번 PR 에서 돌지 않았다.\n"
            + scenes + render_unseen(unseen))


def render_report(report, unseen=()):
    entries = sorted(report["scenarios"], key=lambda e: ORDER.index(compare(e)))
    kinds = [compare(e) for e in entries]
    counts = " · ".join(f"{kind} {kinds.count(kind)}" for kind in ORDER if kind in kinds)
    lines = [f"### 코치 응답 평가: {counts or '부른 장면 없음'}", "",
             f"프롬프트가 바뀐 장면을 전·후 프롬프트로 한 번씩 불렀다. 모델 `{report['model']}`, 호출 {report['calls']}회.",
             "한 번씩만 불러서 전후 차이가 우연일 수 있다. 확인 필요가 나오면 아래에서 두 답을 읽고 판단한다. "
             "영상 없이 장면 글만 보내는 경보라 운영 응답의 재현은 아니다.", ""]
    if entries:
        lines += ["| 비교 | 장면 | 전 결과 | 후 결과 |", "|---|---|---|---|"]
    for entry, kind in zip(entries, kinds):
        lines.append(f"| {'**' + kind + '**' if kind == WORSE else kind} | {entry['title']} (`{entry['id']}`) "
                     f"| {cell(entry['before'])} | {cell(entry['after'])} |")
    if report["left_out"]:
        lines += ["", "프롬프트가 바뀌었지만 설정(`COACH_EVAL_MAX_SCENARIOS`·`COACH_EVAL_CASES`)으로 부르지 않은 장면: "
                  + ", ".join(report["left_out"])]
    lines.append(render_unseen(unseen))
    for entry, kind in zip(entries, kinds):
        lines.append(f"<details><summary>{entry['id']} 전후 답 ({kind})</summary>\n\n"
                     + reply_block("전", entry["kind"], entry["before"]) + "\n\n"
                     + reply_block("후", entry["kind"], entry["after"]) + "\n\n</details>")
    return "\n".join(lines) + "\n"


def env(name, default=""):
    return os.environ.get(name, "").strip() or default


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--scenarios", default=str(HERE / "scenarios.json"))
    parser.add_argument("--before", help="바꾸기 전 direct-video 프롬프트 폴더. 주면 달라진 장면만 전·후로 부른다")
    parser.add_argument("--changed-files", help="PR 에서 바뀐 파일 목록(줄마다 저장소 기준 경로 하나)")
    parser.add_argument("--summary", help="마크다운 결과를 쓸 파일(PR 댓글·잡 요약용)")
    parser.add_argument("--json", dest="json_out", help="원자료를 쓸 파일. changed 가 프롬프트가 바뀐 장면이다")
    parser.add_argument("--no-judge", action="store_true")
    parser.add_argument("--strict", action="store_true", help="후 결과에 통과가 아닌 장면이 있으면 1로 끝낸다")
    args = parser.parse_args(argv)

    doc = json.loads(Path(args.scenarios).read_text(encoding="utf-8"))
    files = Path(args.changed_files).read_text(encoding="utf-8").splitlines() if args.changed_files else []
    unseen = unseen_files(doc["scenarios"], files)
    changed = [s["id"] for s in changed_scenarios(doc["scenarios"], args.before)]
    key = env("GEMINI_COACH_API_KEY")
    report = {"changed": changed, "calls": 0, "scenarios": []}
    if not changed:
        text = render_not_changed(unseen)
    elif not key:
        text = render_skip(f"GEMINI_COACH_API_KEY 가 없어 {SKIP_MESSAGE}. (포크 PR 이거나 저장소 시크릿이 아직 없는 경우)",
                           changed, unseen)
    else:
        model = env("GEMINI_MODEL", DEFAULT_MODEL)
        report = run(doc, key, model, env("COACH_EVAL_JUDGE_MODEL", model), not args.no_judge, before_dir=args.before,
                     max_scenarios=int(env("COACH_EVAL_MAX_SCENARIOS", DEFAULT_MAX_SCENARIOS)),
                     cases={c.strip() for c in env("COACH_EVAL_CASES").split(",") if c.strip()})
        text = render_report(report, unseen)
    print(text)
    if args.summary:
        Path(args.summary).write_text(text, encoding="utf-8")
    if args.json_out:
        Path(args.json_out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    bad = any(verdict_of(e["after"]) != "통과" for e in report["scenarios"])
    return 1 if (args.strict and bad) else 0


if __name__ == "__main__":
    sys.exit(main())
