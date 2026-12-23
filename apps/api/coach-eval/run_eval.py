#!/usr/bin/env python3
"""코치 응답 평가(SOMA-1318).

저장소의 실제 프롬프트 파일(apps/api/src/main/resources/coaching/direct-video/**)로 코치를 가상 장면마다 한 번씩 부르고,
scenarios.json 의 기준으로 판정한다. 규칙 검사(글자 수·질문 수·금지어 등)가 기본이고, 키가 있으면 같은 모델이
기준 문장을 판정하는 호출을 장면마다 한 번 더 한다(--no-judge 로 끈다).

운영 코치와 같은 점·다른 점
- 같다: 프롬프트 파일, 모델 이름(GEMINI_MODEL, 기본 gemini-3-flash-preview), 키(GEMINI_COACH_API_KEY).
- 다르다: 영상 없이 장면 설명 글만 보낸다. 서버가 하는 단계 정하기·분류·되풀이 걸러내기·줄이기는 하지 않는다.
  그래서 이 평가는 「프롬프트가 나빠졌는지」를 보는 경보이고 운영 응답의 재현이 아니다.

환경 변수
- GEMINI_COACH_API_KEY  없으면 호출하지 않고 「키 없음으로 건너뜀」을 남기고 0 으로 끝난다.
- GEMINI_MODEL          코치 모델. 판정 모델은 COACH_EVAL_JUDGE_MODEL(기본은 같은 모델).
- COACH_EVAL_MAX_SCENARIOS  호출할 장면 수 상한(기본 9). 호출 수 상한은 장면 수 × (1 + 판정 1).
- COACH_EVAL_CASES      쉼표로 고른 장면 id 만 돌린다.

종료 코드: 기본은 규칙 위반이 있어도 0(경보). --strict 이면 위반 시 1. 모델 호출 오류는 위반이 아니라 「오류」로 센다.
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
SKIP_MESSAGE = "키 없음으로 건너뜀"
DEFAULT_MODEL = "gemini-3-flash-preview"
REPLY_TOKEN_LIMIT = 4096  # GeminiDirectVideoModel.REPLY_TOKEN_LIMIT 와 같다
ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
PLACEHOLDER = re.compile(r"\[(?:인물|상대|대사|바람|동사|지금 단계|이번 응답|버릇이 나온 대사|짧은 이유 한 구절)\]")
TIME_REF = re.compile(r"\d+\s*:\s*\d{2}|\d+\s*초(?!록)")


# ---------------------------------------------------------------- 프롬프트 조립

def read(name, prompt_dir=PROMPT_DIR):
    return (Path(prompt_dir) / (name + ".txt")).read_text(encoding="utf-8").strip()


def build_first(scenario, prompt_dir=PROMPT_DIR):
    scene = scenario["scene"]
    system = read("practice-loop", prompt_dir)
    user = (
        "배우가 올린 테이크의 설명이다. 영상 대신 글로 준다. 이 글에 있는 것만 보고 들은 것으로 쓴다.\n\n"
        f"배우가 적은 장면: {scene['actor_note']}\n"
        f"들린 대사: {scene['heard']}\n"
        f"보인 것: {scene['seen']}\n\n"
        "첫 응답을 쓴다."
    )
    return system, user


def build_turn(scenario, prompt_dir=PROMPT_DIR):
    parts = [read("practice-loop-turn", prompt_dir), "[이번 응답]", read("tasks/ko/" + scenario["task"], prompt_dir)]
    if scenario.get("root"):
        parts.append("이 문제를 푸는 길:\n" + read("roots/ko/" + scenario["root"], prompt_dir))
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


# ---------------------------------------------------------------- 실행과 보고

def run(scenarios_doc, key, model, judge_model, use_judge=True, generate=None, prompt_dir=PROMPT_DIR,
        max_scenarios=9, cases=None):
    generate = generate or call_gemini
    scenarios = [s for s in scenarios_doc["scenarios"] if not cases or s["id"] in cases][:max_scenarios]
    common = scenarios_doc.get("common_rules", {})
    results, calls = [], 0
    for scenario in scenarios:
        entry = {"id": scenario["id"], "title": scenario["title"], "problems": [], "judge": [], "error": None, "reply": ""}
        try:
            system, user = build(scenario, prompt_dir)
            entry["reply"] = generate(model, system, user, key)
            calls += 1
            entry["problems"] = check_rules(scenario, entry["reply"], common)
            if use_judge:
                message = parse_reply(scenario["kind"], entry["reply"])[0]
                try:
                    verdict = generate(judge_model, JUDGE_SYSTEM, judge_prompt(scenario, message), key, True)
                    calls += 1
                    entry["judge"] = parse_judge(verdict, scenario["criteria"])
                except (RuntimeError, ValueError, KeyError, json.JSONDecodeError) as error:
                    entry["judge_error"] = str(error)[:120]
        except (RuntimeError, OSError) as error:
            entry["error"] = str(error)[:200]
        results.append(entry)
    return {"model": model, "judge_model": judge_model if use_judge else None, "calls": calls, "scenarios": results}


def verdict_of(entry):
    if entry["error"]:
        return "오류"
    if entry["problems"] or any(not j["pass"] for j in entry["judge"]):
        return "확인 필요"
    return "통과"


def render_skip(reason):
    return f"### 코치 응답 평가\n\n{reason}\n\n모델 호출은 하지 않았다. 규칙 검사·판정은 이번 PR 에서 돌지 않았다.\n"


def render_report(report):
    rows = [verdict_of(e) for e in report["scenarios"]]
    check, errors = rows.count("확인 필요"), rows.count("오류")
    head = [f"### 코치 응답 평가: {rows.count('통과')}/{len(rows)} 통과" + (f", 확인 필요 {check}" if check else "")
            + (f", 오류 {errors}" if errors else ""), "",
            f"모델 `{report['model']}`, 호출 {report['calls']}회. 영상 없이 장면 글만 보내는 경보용 평가라 운영 응답의 재현은 아니다. "
            "같은 프롬프트도 호출마다 답이 달라질 수 있으니 확인 필요가 나오면 응답을 읽고 판단한다.", "",
            "| 장면 | 결과 | 규칙 위반 | 판정 실패 |", "|---|---|---|---|"]
    for entry, result in zip(report["scenarios"], rows):
        failed = [j["criterion"] for j in entry["judge"] if not j["pass"]]
        problems = "; ".join(entry["problems"]) or ("오류: " + entry["error"] if entry["error"] else "-")
        head.append(f"| {entry['id']} | {result} | {problems} | {'; '.join(failed) or ('판정 못 함' if entry.get('judge_error') else '-')} |")
    detail = []
    for entry, result in zip(report["scenarios"], rows):
        if result == "통과" or not entry["reply"]:
            continue
        reasons = " / ".join(f"{j['criterion']} → {j['reason']}" for j in entry["judge"] if not j["pass"])
        detail.append(f"<details><summary>{entry['id']} 응답</summary>\n\n```\n{entry['reply'].strip()[:1500]}\n```\n"
                      + (f"\n판정 이유: {reasons}\n" if reasons else "") + "\n</details>")
    return "\n".join(head + [""] + detail) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--scenarios", default=str(HERE / "scenarios.json"))
    parser.add_argument("--summary", help="마크다운 결과를 쓸 파일(PR 댓글·잡 요약용)")
    parser.add_argument("--json", dest="json_out", help="원자료를 쓸 파일")
    parser.add_argument("--no-judge", action="store_true")
    parser.add_argument("--strict", action="store_true", help="규칙 위반·판정 실패·오류가 있으면 1로 끝낸다")
    args = parser.parse_args(argv)

    key = os.environ.get("GEMINI_COACH_API_KEY", "").strip()
    if not key:
        text = render_skip(f"GEMINI_COACH_API_KEY 가 없어 {SKIP_MESSAGE}. (포크 PR 이거나 저장소 시크릿이 아직 없는 경우)")
        print(text)
        if args.summary:
            Path(args.summary).write_text(text, encoding="utf-8")
        return 0
    model = os.environ.get("GEMINI_MODEL", "").strip() or DEFAULT_MODEL
    judge_model = os.environ.get("COACH_EVAL_JUDGE_MODEL", "").strip() or model
    cases = {c for c in os.environ.get("COACH_EVAL_CASES", "").split(",") if c}
    limit = int(os.environ.get("COACH_EVAL_MAX_SCENARIOS", "9") or 9)
    doc = json.loads(Path(args.scenarios).read_text(encoding="utf-8"))
    report = run(doc, key, model, judge_model, not args.no_judge, max_scenarios=limit, cases=cases)
    text = render_report(report)
    print(text)
    if args.summary:
        Path(args.summary).write_text(text, encoding="utf-8")
    if args.json_out:
        Path(args.json_out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    bad = any(verdict_of(e) != "통과" for e in report["scenarios"])
    return 1 if (args.strict and bad) else 0


if __name__ == "__main__":
    sys.exit(main())
