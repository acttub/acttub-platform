"""run_eval.py 단위 테스트. 모델은 부르지 않는다(가짜 응답).
실행: python3 -m unittest discover -s apps/api/coach-eval
"""
import io
import json
import os
import re
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_eval  # noqa: E402

DOC = json.loads((Path(__file__).resolve().parent / "scenarios.json").read_text(encoding="utf-8"))
COMMON = DOC["common_rules"]
BY_ID = {s["id"]: s for s in DOC["scenarios"]}

GOOD_FIRST = "<코치>\n이 장면에서 이 사람은 엄마한테서 결국 뭘 얻어 내고 싶었어요?\n</코치>\n<설계>\n근본 문제: 2\n</설계>"
GOOD_TURN = "<생각>\n배우가 한 말: 피곤\n</생각>\n네, 많이 피곤했군요. 엄마한테 하고 싶은 말은 뭐였어요?"


class Scenarios(unittest.TestCase):
    def test_bundle_shape(self):
        self.assertTrue(6 <= len(DOC["scenarios"]) <= 14)
        self.assertEqual({s["kind"] for s in DOC["scenarios"]}, {"first", "turn"})
        for s in DOC["scenarios"]:
            self.assertTrue(s["criteria"], s["id"])
        self.assertEqual(len({s["id"] for s in DOC["scenarios"]}), len(DOC["scenarios"]))

    def test_every_scenario_builds_from_real_prompt_files(self):
        for s in DOC["scenarios"]:
            system, user = run_eval.build(s)
            self.assertGreater(len(system), 1000, s["id"])
            self.assertTrue(user.strip())
        system, _ = run_eval.build(BY_ID["find-action"])
        self.assertIn("이 문제를 푸는 길", system)
        self.assertIn("[이번 응답]", system)

    def test_prompt_dir_is_the_repo_prompt_directory(self):
        self.assertTrue((run_eval.PROMPT_DIR / "practice-loop.txt").is_file())
        self.assertTrue(str(run_eval.PROMPT_DIR).endswith("src/main/resources/coaching/direct-video"))


class Rules(unittest.TestCase):
    def check(self, sid, text):
        return run_eval.check_rules(BY_ID[sid], text, COMMON)

    def test_good_first_passes(self):
        self.assertEqual(self.check("first-question-purpose", GOOD_FIRST), [])

    def test_first_too_long_placeholder_and_forbidden_word(self):
        text = "<코치>\n이 장면에서 [인물]은 엄마한테서 결국 어떤 의도로 뭘 얻어 내고 싶었는지 한번 말해 줄 수 있어요?\n</코치><설계>x</설계>"
        problems = "|".join(self.check("first-question-purpose", text))
        self.assertIn("자를 넘는다", problems)
        self.assertIn("[인물]", problems)
        self.assertIn("의도", problems)

    def test_first_unclosed_blocks_and_time_reference(self):
        problems = "|".join(self.check("first-question-purpose", "<코치>0:23에서 뭘 원했어요?"))
        self.assertIn("<코치> 블록", problems)
        self.assertIn("<설계> 블록", problems)

    def test_time_reference_is_caught(self):
        text = "<코치>0:23에서 뭘 원했어요?</코치><설계>x</설계>"
        self.assertIn("영상 시간", "|".join(self.check("first-question-purpose", text)))

    def test_turn_good_and_thinking_stripped(self):
        self.assertEqual(self.check("reask-misread", GOOD_TURN), [])
        message, closed, _ = run_eval.parse_reply("turn", GOOD_TURN)
        self.assertTrue(closed)
        self.assertNotIn("배우가 한 말", message)

    def test_turn_two_questions_and_not_polite(self):
        text = "<생각>x</생각>\n그게 뭐예요? 왜 그랬어요? 알겠습니다."
        problems = "|".join(self.check("reask-misread", text))
        self.assertIn("질문이 2개", problems)
        self.assertIn("해요체", problems)

    def test_correction_must_not_defend(self):
        text = "<생각>x</생각>\n죄송해요, 잘못 봤어요. 그 장면에서 뭘 하려던 거예요?"
        problems = "|".join(self.check("actor-corrects", text))
        self.assertIn("죄송", problems)
        self.assertIn("잘못 봤", problems)

    def test_wrap_up_must_not_ask_and_must_name_action(self):
        ok = "<생각>x</생각>\n맞아요, 눈을 보고 한 박자 기다리면 엄마가 알아채요."
        self.assertEqual(self.check("wrap-up-leaving", ok), [])
        problems = "|".join(self.check("wrap-up-leaving", "<생각>x</생각>\n더 해 볼까요?"))
        self.assertIn("질문이 1개", problems)
        self.assertIn("들어가야 할 말", problems)

    def test_wrap_done_repeat_is_caught(self):
        bad = "<생각>x</생각>\n한 박자 기다린 건 좋아요. 다음엔 한 박자 더 기다려 보세요."
        self.assertIn("쓰면 안 되는 말", "|".join(self.check("wrap-done-no-repeat", bad)))

    def test_empty_reply(self):
        self.assertIn("비었다", "|".join(self.check("reask-misread", "<생각>x</생각>")))

    def test_missing_thinking_block(self):
        self.assertIn("<생각>", "|".join(self.check("reask-misread", "네, 그랬군요. 뭐였어요?")))


class Judge(unittest.TestCase):
    def test_parse_fenced_json(self):
        text = '```json\n{"results":[{"criterion":"가","pass":true,"reason":"ok"},{"criterion":"나","pass":false,"reason":"no"}]}\n```'
        self.assertEqual([p["pass"] for p in run_eval.parse_judge(text, ["가", "나"])], [True, False])

    def test_parse_wrong_count_raises(self):
        with self.assertRaises(ValueError):
            run_eval.parse_judge('{"results":[]}', ["가"])


def fake_generate(reply_for, passes=True):
    seen = []

    def generate(model, system, user, key, json_mode=False):
        seen.append((model, json_mode))
        if json_mode:
            n = len(re.findall(r"^\d+\. ", user, re.M))
            return json.dumps({"results": [{"criterion": "x", "pass": passes, "reason": "질문이 둘이다"} for _ in range(n)]})
        return reply_for(system, user)
    generate.seen = seen
    return generate


def reply(system, user):
    return GOOD_FIRST if "첫 응답을 쓴다" in user else GOOD_TURN


class Run(unittest.TestCase):
    def test_run_counts_calls_and_limits(self):
        gen = fake_generate(reply)
        report = run_eval.run(DOC, "k", "m", "j", True, generate=gen, max_scenarios=3)
        self.assertEqual(len(report["scenarios"]), 3)
        self.assertEqual(report["calls"], 6)
        self.assertEqual(sum(1 for _, js in gen.seen if js), 3)
        self.assertTrue(all(model == ("j" if js else "m") for model, js in gen.seen))

    def test_no_judge_halves_calls_and_cases_filter(self):
        gen = fake_generate(reply)
        report = run_eval.run(DOC, "k", "m", "m", False, generate=gen, cases={"reask-misread", "show-gap"})
        self.assertEqual(report["calls"], 2)
        self.assertEqual({e["id"] for e in report["scenarios"]}, {"reask-misread", "show-gap"})

    def test_full_run_is_within_call_cap(self):
        report = run_eval.run(DOC, "k", "m", "m", True, generate=fake_generate(reply))
        self.assertLessEqual(report["calls"], 2 * len(DOC["scenarios"]))
        self.assertLessEqual(len(DOC["scenarios"]), 14)

    def test_model_error_is_error_not_crash(self):
        def boom(*a, **k):
            raise RuntimeError("HTTP 429")
        report = run_eval.run(DOC, "k", "m", "m", True, generate=boom, max_scenarios=2)
        self.assertEqual([run_eval.verdict_of(e["after"]) for e in report["scenarios"]], ["오류", "오류"])
        self.assertIn("HTTP 429", run_eval.render_report(report))

    def test_judge_failure_marks_needs_check_and_report_lists_it(self):
        report = run_eval.run(DOC, "k", "m", "m", True, generate=fake_generate(reply, passes=False), cases={"reask-misread"})
        text = run_eval.render_report(report)
        self.assertEqual(run_eval.verdict_of(report["scenarios"][0]["after"]), "확인 필요")
        self.assertIn("확인 필요(전과 비교 못 함) 1", text)
        self.assertIn("질문이 둘이다", text)

    def test_all_pass_report(self):
        report = run_eval.run(DOC, "k", "m", "m", True, generate=fake_generate(reply), cases={"reask-misread"})
        self.assertIn("코치 응답 평가: 통과 1\n", run_eval.render_report(report))

    def test_unreadable_judgement_is_not_a_pass(self):
        for verdict in ('{"results": "x"}', "[]", "말"):
            def generate(model, system, user, key, json_mode=False):
                return verdict if json_mode else reply(system, user)
            report = run_eval.run(DOC, "k", "m", "m", True, generate=generate, cases={"reask-misread"})
            self.assertEqual(run_eval.verdict_of(report["scenarios"][0]["after"]), "판정 못 함", verdict)


BAD_TURN = "<생각>x</생각>\n그게 뭐예요? 왜 그랬어요?"


class BeforeAfter(unittest.TestCase):
    """바꾸기 전 프롬프트 폴더를 임시로 만들고 지금 프롬프트를 후로 본다."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)
        self.before = self.tmp / "direct-video"
        shutil.copytree(run_eval.PROMPT_DIR, self.before)

    def edit(self, name):
        path = self.before / (name + ".txt")
        path.write_text("바꾸기 전 지시\n" + path.read_text(encoding="utf-8"), encoding="utf-8")

    def run_with(self, before_reply, after_reply, **options):
        """전 프롬프트에는 「바꾸기 전 지시」가 들어 있어 그것으로 어느 쪽 호출인지 가른다."""
        gen = fake_generate(lambda system, user: before_reply if "바꾸기 전 지시" in system else after_reply)
        return run_eval.run(DOC, "k", "m", "m", generate=gen, before_dir=self.before, **options)

    def main(self, *args, changed_files=(), env=None, generate=None):
        files, out, raw = self.tmp / "files.txt", self.tmp / "s.md", self.tmp / "r.json"
        files.write_text("\n".join(changed_files), encoding="utf-8")
        names = ("GEMINI_COACH_API_KEY", "GEMINI_MODEL", "COACH_EVAL_JUDGE_MODEL", "COACH_EVAL_MAX_SCENARIOS", "COACH_EVAL_CASES")
        generate = generate or mock.Mock(side_effect=AssertionError("호출하면 안 된다"))
        with mock.patch.dict(os.environ, {**dict.fromkeys(names, ""), **(env or {})}), \
                mock.patch.object(run_eval, "call_gemini", generate), mock.patch("sys.stdout", io.StringIO()):
            code = run_eval.main(["--before", str(self.before), "--changed-files", str(files),
                                  "--summary", str(out), "--json", str(raw), *args])
        return code, out.read_text(encoding="utf-8"), json.loads(raw.read_text(encoding="utf-8"))

    def test_only_scenarios_with_a_different_prompt_are_called(self):
        self.edit("tasks/ko/reask")
        report = self.run_with(GOOD_TURN, GOOD_TURN)
        self.assertEqual(report["changed"], ["reask-misread"])
        self.assertEqual([e["id"] for e in report["scenarios"]], ["reask-misread"])
        self.assertEqual(report["calls"], 4)

    def test_shared_prompt_changes_every_turn_scenario_but_not_first(self):
        self.edit("practice-loop-turn")
        changed = {s["id"] for s in run_eval.changed_scenarios(DOC["scenarios"], self.before)}
        self.assertEqual(changed, {s["id"] for s in DOC["scenarios"] if s["kind"] == "turn"})

    def test_full_change_is_within_56_calls(self):
        self.edit("practice-loop")
        self.edit("practice-loop-turn")
        self.assertEqual(self.run_with(GOOD_TURN, GOOD_TURN)["calls"], 4 * len(DOC["scenarios"]))

    def test_passed_before_and_broken_after_is_newly_worse_and_comes_first(self):
        self.edit("practice-loop-turn")
        # 규칙만 본다. wrap-up-leaving 은 질문하면 안 되는 장면이라 GOOD_TURN 이 전후 모두 위반이다.
        report = self.run_with(GOOD_TURN, BAD_TURN, use_judge=False, cases={"wrap-up-leaving", "reask-misread"})
        report["scenarios"].reverse()
        kinds = {e["id"]: run_eval.compare(e) for e in report["scenarios"]}
        self.assertEqual(kinds, {"reask-misread": "새로 나빠짐", "wrap-up-leaving": "원래부터 확인 필요"})
        text = run_eval.render_report(report)
        rows = [line for line in text.splitlines() if line.startswith("| ")][1:]
        self.assertTrue(rows[0].startswith("| **새로 나빠짐** |") and "| 통과 | 확인 필요: 질문이 2개" in rows[0], rows[0])
        self.assertTrue(rows[1].startswith("| 원래부터 확인 필요 |"), rows[1])
        self.assertIn("새로 나빠짐 1 · 원래부터 확인 필요 1", text)
        self.assertIn("엄마한테 하고 싶은 말은 뭐였어요?", text)
        self.assertIn("그게 뭐예요? 왜 그랬어요?", text)
        self.assertIn("우연일 수 있다", text)

    def test_better_after(self):
        self.edit("tasks/ko/reask")
        self.assertEqual(run_eval.compare(self.run_with(BAD_TURN, GOOD_TURN)["scenarios"][0]), "나아짐")

    def test_failed_before_call_is_not_reported_as_newly_worse(self):
        self.edit("tasks/ko/reask")

        def generate(model, system, user, key, json_mode=False):
            if "바꾸기 전 지시" in system:
                raise RuntimeError("HTTP 503")
            return BAD_TURN
        report = run_eval.run(DOC, "k", "m", "m", False, generate=generate, before_dir=self.before)
        self.assertEqual(run_eval.compare(report["scenarios"][0]), "확인 필요(전과 비교 못 함)")

    def test_prompt_file_missing_before_is_no_base_not_failure(self):
        (self.before / "tasks/ko/reask.txt").unlink()
        report = self.run_with(GOOD_TURN, GOOD_TURN)
        entry = report["scenarios"][0]
        self.assertEqual((entry["id"], entry["before"], run_eval.verdict_of(entry["after"])), ("reask-misread", None, "통과"))
        self.assertEqual(report["calls"], 2)
        self.assertIn("| 전 없음 | 통과 |", run_eval.render_report(report))

    def test_prompt_file_missing_after_is_error_not_crash(self):
        self.edit("tasks/ko/reask")
        after = self.tmp / "after"
        shutil.copytree(run_eval.PROMPT_DIR, after)
        (after / "tasks/ko/reask.txt").unlink()
        report = self.run_with(GOOD_TURN, GOOD_TURN, prompt_dir=after)
        self.assertEqual(run_eval.compare(report["scenarios"][0]), "오류")
        self.assertIn("프롬프트 파일이 없다", run_eval.render_report(report))

    def test_reply_with_code_fence_or_tag_does_not_break_the_report(self):
        self.edit("tasks/ko/reask")
        text = run_eval.render_report(self.run_with(GOOD_TURN, "<생각>x</생각>\n```\n</details>뭐였어요?"))
        self.assertEqual(text.count("```"), 4)
        self.assertEqual(run_eval.plain("a</details>\nb"), "a&lt;/details> b")

    def test_main_no_changed_scenario_calls_nothing_and_names_unseen_files(self):
        unseen = run_eval.COACHING_ROOT + "direct-video/purpose/talk/direct.txt"
        code, text, raw = self.main("--strict", changed_files=[unseen, "apps/web/a.ts"], env={"GEMINI_COACH_API_KEY": "k"})
        self.assertEqual((code, raw["changed"], raw["calls"]), (0, [], 0))
        self.assertIn(run_eval.NOT_CHANGED, text)
        self.assertIn("이 평가가 보지 않음", text)
        self.assertIn(f"- `{unseen}`", text)
        self.assertNotIn("apps/web", text)
        self.assertNotIn(run_eval.SKIP_MESSAGE, text)

    def test_main_missing_key_names_changed_scenarios(self):
        self.edit("tasks/ko/reask")
        seen = run_eval.COACHING_ROOT + "direct-video/tasks/ko/reask.txt"
        code, text, raw = self.main(changed_files=[seen])
        self.assertEqual((code, raw["changed"]), (0, ["reask-misread"]))
        self.assertIn(run_eval.SKIP_MESSAGE, text)
        self.assertIn("프롬프트가 바뀐 장면: reask-misread", text)
        self.assertNotIn("이 평가가 보지 않음", text)

    def test_main_empty_settings_use_defaults_and_set_ones_apply(self):
        self.edit("practice-loop")
        self.edit("practice-loop-turn")
        gen = fake_generate(reply)
        _, _, raw = self.main(env={"GEMINI_COACH_API_KEY": "k"}, generate=gen)
        self.assertEqual((raw["calls"], raw["left_out"]), (4 * len(DOC["scenarios"]), []))
        self.assertEqual({model for model, _ in gen.seen}, {run_eval.DEFAULT_MODEL})

        gen = fake_generate(reply)
        _, text, raw = self.main(generate=gen, env={
            "GEMINI_COACH_API_KEY": "k", "COACH_EVAL_JUDGE_MODEL": "j", "COACH_EVAL_MAX_SCENARIOS": "1",
            "COACH_EVAL_CASES": "show-gap, reask-misread"})
        self.assertEqual([e["id"] for e in raw["scenarios"]], ["show-gap"])
        self.assertEqual({model for model, js in gen.seen if js}, {"j"})
        self.assertEqual(len(raw["left_out"]), len(DOC["scenarios"]) - 1)
        self.assertIn("부르지 않은 장면", text)


class Request(unittest.TestCase):
    """모델에 보내는 요청. 네트워크 자리만 가짜다."""

    def send(self, payload, model="gemini-3-flash-preview", json_mode=False):
        self.opened = mock.Mock(side_effect=lambda *a, **k: io.BytesIO(json.dumps(payload).encode()))
        with mock.patch("urllib.request.urlopen", self.opened):
            text = run_eval.call_gemini(model, "지시", "말", "k", json_mode)
        return text, json.loads(self.opened.call_args.args[0].data)["generationConfig"]

    def answer(self, reason="STOP"):
        return {"candidates": [{"content": {"parts": [{"text": "네"}]}, "finishReason": reason}]}

    def test_coach_request_matches_production_settings(self):
        text, config = self.send(self.answer())
        self.assertEqual(text, "네")
        self.assertEqual(config, {"thinkingConfig": {"thinkingLevel": "LOW"}, "maxOutputTokens": 4096})
        _, config = self.send(self.answer(), model="gemini-2.5-flash")
        self.assertEqual(config["thinkingConfig"], {"thinkingBudget": 0})

    def test_judge_request_asks_for_json(self):
        _, config = self.send(self.answer(), json_mode=True)
        self.assertEqual(config["responseMimeType"], "application/json")
        self.assertNotIn("maxOutputTokens", config)

    def test_reply_cut_by_the_token_limit_and_read_timeout_are_errors(self):
        with self.assertRaisesRegex(RuntimeError, "출력 한도"):
            self.send(self.answer("MAX_TOKENS"))
        with mock.patch("urllib.request.urlopen", side_effect=TimeoutError()), \
                self.assertRaisesRegex(RuntimeError, "연결 실패"):
            run_eval.call_gemini("m", "s", "u", "k")


class Main(unittest.TestCase):
    def test_missing_key_skips_without_failing(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {"GEMINI_COACH_API_KEY": ""}):
            out = Path(tmp) / "s.md"
            with mock.patch.object(run_eval, "call_gemini", side_effect=AssertionError("호출하면 안 된다")):
                code = run_eval.main(["--summary", str(out), "--strict"])
            self.assertEqual(code, 0)
            self.assertIn("키 없음으로 건너뜀", out.read_text(encoding="utf-8"))

    def test_strict_exit_code_and_outputs(self):
        env = {"GEMINI_COACH_API_KEY": "secret-key", "COACH_EVAL_CASES": "reask-misread"}
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, env):
            out, raw = Path(tmp) / "s.md", Path(tmp) / "r.json"
            with mock.patch.object(run_eval, "call_gemini", return_value="네, 그랬군요. 뭐였어요? 왜요?"):
                self.assertEqual(run_eval.main(["--no-judge", "--summary", str(out)]), 0)
                self.assertEqual(run_eval.main(["--no-judge", "--strict", "--json", str(raw)]), 1)
            self.assertIn("확인 필요", out.read_text(encoding="utf-8"))
            self.assertNotIn("secret-key", raw.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
