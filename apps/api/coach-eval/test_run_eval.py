"""run_eval.py 단위 테스트. 모델은 부르지 않는다(가짜 응답).
실행: python3 -m unittest discover -s apps/api/coach-eval
"""
import io
import json
import os
import re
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
        self.assertTrue(6 <= len(DOC["scenarios"]) <= 10)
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
        self.assertLessEqual(len(DOC["scenarios"]), 10)

    def test_model_error_is_error_not_crash(self):
        def boom(*a, **k):
            raise RuntimeError("HTTP 429")
        report = run_eval.run(DOC, "k", "m", "m", True, generate=boom, max_scenarios=2)
        self.assertEqual([run_eval.verdict_of(e) for e in report["scenarios"]], ["오류", "오류"])
        self.assertIn("HTTP 429", run_eval.render_report(report))

    def test_judge_failure_marks_needs_check_and_report_lists_it(self):
        report = run_eval.run(DOC, "k", "m", "m", True, generate=fake_generate(reply, passes=False), cases={"reask-misread"})
        text = run_eval.render_report(report)
        self.assertEqual(run_eval.verdict_of(report["scenarios"][0]), "확인 필요")
        self.assertIn("확인 필요 1", text)
        self.assertIn("reask-misread 응답", text)

    def test_all_pass_report(self):
        report = run_eval.run(DOC, "k", "m", "m", True, generate=fake_generate(reply), cases={"reask-misread"})
        self.assertIn("1/1 통과", run_eval.render_report(report))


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
