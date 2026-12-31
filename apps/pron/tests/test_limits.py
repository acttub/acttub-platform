"""녹음 길이와 대본 길이의 한도, 못 푸는 파일(모델 없이 돈다)."""
import os
import subprocess
import sys

import numpy as np
import pytest
import soundfile as sf
import torch
from fastapi.testclient import TestClient

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import app as service  # noqa: E402
import pronscore  # noqa: E402

# with 로 열지 않아 기동 때 모델을 올리지 않는다.
client = TestClient(service.app, raise_server_exceptions=False)


def _file(path, seconds, sr=8_000, channels=1, amp=0.3):
    t = np.arange(int(seconds * sr)) / sr
    data = np.repeat((amp * np.sin(2 * np.pi * 220 * t))[:, None], channels, axis=1)
    sf.write(str(path), data, sr)
    return path


def _measure(path, text="안녕"):
    with open(path, "rb") as f:
        return client.post("/measure", files={"audio": (os.path.basename(path), f)}, data={"text": text})


def test_자르기_전_길이가_한도를_넘으면_풀지_않는다(tmp_path, monkeypatch):
    path = _file(tmp_path / "long.flac", pronscore.RAW_SECONDS + 1, amp=0.0)
    monkeypatch.setattr(sf, "read", lambda *a, **k: pytest.fail("풀지 않아야 한다"))
    with pytest.raises(pronscore.TooLong):
        pronscore.load(path)


def test_채널이_많아_푼_크기가_한도를_넘어도_풀지_않는다(tmp_path, monkeypatch):
    monkeypatch.setattr(pronscore, "RAW_SAMPLES", 10_000)
    with pytest.raises(pronscore.TooLong):
        pronscore.load(_file(tmp_path / "wide.wav", 1, channels=8))


def test_ffmpeg_로_푸는_형식도_한도에서_멈춘다(tmp_path, monkeypatch):
    monkeypatch.setattr(pronscore, "RAW_SECONDS", 2)
    m4a = tmp_path / "long.m4a"
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(_file(tmp_path / "a.wav", 5)), str(m4a)], check=True)
    with pytest.raises(pronscore.TooLong):
        pronscore.load(m4a)


def test_한도_안의_m4a_는_그대로_읽는다(tmp_path):
    m4a = tmp_path / "ok.m4a"
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(_file(tmp_path / "a.wav", 3)), str(m4a)], check=True)
    assert abs(len(pronscore.load(m4a)) / 16_000 - 3) < 0.2


def test_소리가_아닌_파일과_긴_녹음과_긴_글은_422_다(tmp_path):
    broken = tmp_path / "broken.m4a"
    broken.write_bytes(b"not audio" * 50)
    answer = _measure(broken)
    assert (answer.status_code, answer.json()["detail"]) == (422, "audio_unreadable")
    answer = _measure(_file(tmp_path / "long.wav", pronscore.MAX_SECONDS + 5))
    assert (answer.status_code, answer.json()["detail"]) == (422, "audio_too_long")
    short = _file(tmp_path / "short.wav", 2)
    answer = _measure(short, "가" * (service.MAX_TEXT + 1))
    assert (answer.status_code, answer.json()["detail"]) == (422, "text_too_long")
    assert _measure(short, "가" * service.MAX_TEXT).status_code == 200


def test_녹음이_음소열보다_짧으면_문장_전체로_견주지_않는다(monkeypatch):
    class Tokenizer:
        pad_token_id = 0

        def get_vocab(self):
            return {"[PAD]": 0, "|": 1, "G": 2, "A": 3, "N": 4, "M": 5}

    monkeypatch.setattr(pronscore, "model", lambda: (type("P", (), {"tokenizer": Tokenizer()})(), None))
    monkeypatch.setattr(pronscore, "load", lambda path: torch.zeros(16_000))
    monkeypatch.setattr(pronscore, "_gop_sentence", lambda *a: pytest.fail("문장 전체로 견주지 않아야 한다"))
    monkeypatch.setattr(pronscore, "log_probs", lambda wav: torch.log_softmax(torch.zeros(3, 6), -1))
    phones = [p for word in pronscore.score_line("a.m4a", "가나 가나")["words"] for p in word["phones"]]
    assert [(p["lpr"], p["start_ms"]) for p in phones] == [(0.0, None)] * 8


def test_한_줄은_음소열과_정렬을_한_번만_만든다(monkeypatch):
    class Tokenizer:
        pad_token_id = 0

        def get_vocab(self):
            return {"[PAD]": 0, "|": 1, "G": 2, "A": 3, "N": 4, "M": 5}

    calls = []
    align, phonemes = pronscore._align, pronscore.phonemes
    monkeypatch.setattr(pronscore, "model", lambda: (type("P", (), {"tokenizer": Tokenizer()})(), None))
    monkeypatch.setattr(pronscore, "load", lambda path: torch.zeros(16_000))
    monkeypatch.setattr(pronscore, "log_probs", lambda wav: torch.log_softmax(torch.zeros(40, 6), -1))
    monkeypatch.setattr(pronscore, "_align", lambda *a: calls.append("align") or align(*a))
    monkeypatch.setattr(pronscore, "phonemes", lambda text: calls.append("phonemes") or phonemes(text))
    pronscore.score_line("a.m4a", "가나 가나")
    assert calls == ["phonemes", "align"]
