"""한국어 낭독 발음 채점 — 대본과 녹음을 받아 어느 어절의 어느 소리가 무엇처럼 들렸는지 짚는다.

방법(CTC-GOP):
  1) 대본 → 표준 발음(연음·비음화·유음화·경음화·격음화·구개음화·ㅎ 약화 규칙) → 음소열(MFA 표기)
  2) 음소 인식 모델 slplab/wav2vec2-xls-r-300m_phone-mfa_korean (Apache-2.0)로 녹음의 음소 확률을 구한다
  3) 음소마다 "대본대로" vs "그 음소를 다른 음소로 바꾼 것" 중 어느 쪽이 녹음을 더 잘 설명하는지 CTC 확률로 비교
     lpr = log P(대본) − max log P(바꾼 것). 음수일수록 다른 소리로 들린 것
     비교 범위(SOMA-967): 강제 정렬로 그 음소가 난 프레임을 찾고, 앞뒤 GOP_WINDOW 개 음소가 난 구간 안에서만 비교한다.
     문장 전체로 비교하면 음소 수 × 바꿔 볼 소리 수 × 녹음 길이만큼 계산·메모리가 커져 24초 줄이 26초·21GB 를 썼다.
     구간으로 바꾸면 같은 줄이 1.2초·2.7GB(대부분 모델 자체), 평가 세트 169개에서 짚은 어절은 168개가 같았다.
  4) 어느 소리를 짚을지는 api(PronunciationRules.flagged)가 정한다. 여기는 음소마다 원래 값(대본 소리·가장 그럴듯한 다른 소리·lpr)만 낸다
"""
import os
import re
import subprocess
import tempfile
import time
from functools import lru_cache

import soundfile as sf
import torch
import torch.nn.functional as F
import torchaudio
from transformers import Wav2Vec2ForCTC, Wav2Vec2Processor

MODEL = os.environ.get("PRON_MODEL", "slplab/wav2vec2-xls-r-300m_phone-mfa_korean")
# 모델 저장소의 커밋(Dockerfile). 이미지 밖에서 돌리면 비어 있어 가장 새것을 받는다.
REVISION = os.environ.get("PRON_MODEL_REVISION")
# 0 이면 예전처럼 문장 전체로 비교한다(되돌리기용).
GOP_WINDOW = int(os.environ.get("PRON_GOP_WINDOW", "2"))
MODEL_VERSION = MODEL.rsplit("/", 1)[-1] + ("+ctc-gop-2" if GOP_WINDOW > 0 else "+ctc-gop-1")

# ── 표준 발음 → 음소 ────────────────────────────────────────────────────────
ONSET = {"ㄱ": "G", "ㄲ": "GG", "ㄴ": "N", "ㄷ": "D", "ㄸ": "DD", "ㄹ": "R", "ㅁ": "M", "ㅂ": "B", "ㅃ": "BB", "ㅅ": "S",
         "ㅆ": "SS", "ㅇ": None, "ㅈ": "J", "ㅉ": "JJ", "ㅊ": "CHh", "ㅋ": "Kh", "ㅌ": "Th", "ㅍ": "Ph", "ㅎ": "H"}
VOWEL = {"ㅏ": "A", "ㅐ": "E", "ㅑ": "iA", "ㅒ": "iE", "ㅓ": "EO", "ㅔ": "E", "ㅕ": "iEO", "ㅖ": "iE", "ㅗ": "O", "ㅘ": "oA",
         "ㅙ": "oE", "ㅚ": "oE", "ㅛ": "iO", "ㅜ": "U", "ㅝ": "uEO", "ㅞ": "oE", "ㅟ": "uI", "ㅠ": "iU", "ㅡ": "EU", "ㅢ": "euI", "ㅣ": "I"}
L_ONSET = list("ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ")
L_VOWEL = list("ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ")
L_CODA = [""] + list("ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ")


def jamo(ch):
    code = ord(ch) - 0xAC00
    return L_ONSET[code // 588], L_VOWEL[(code % 588) // 28], L_CODA[code % 28]


# ── 표준 발음 규칙(핵심만) — 어절 안에서 받침과 다음 첫소리 사이에 적용한다 ──
DOUBLE = {"ㄳ": ("ㄱ", "ㅅ"), "ㄵ": ("ㄴ", "ㅈ"), "ㄶ": ("ㄴ", "ㅎ"), "ㄺ": ("ㄹ", "ㄱ"), "ㄻ": ("ㄹ", "ㅁ"), "ㄼ": ("ㄹ", "ㅂ"),
          "ㄽ": ("ㄹ", "ㅅ"), "ㄾ": ("ㄹ", "ㅌ"), "ㄿ": ("ㄹ", "ㅍ"), "ㅀ": ("ㄹ", "ㅎ"), "ㅄ": ("ㅂ", "ㅅ")}
NEUTRAL = {"ㄱ": "ㄱ", "ㄲ": "ㄱ", "ㅋ": "ㄱ", "ㄷ": "ㄷ", "ㅅ": "ㄷ", "ㅆ": "ㄷ", "ㅈ": "ㄷ", "ㅊ": "ㄷ", "ㅌ": "ㄷ", "ㅎ": "ㄷ",
           "ㅂ": "ㅂ", "ㅍ": "ㅂ", "ㄴ": "ㄴ", "ㄹ": "ㄹ", "ㅁ": "ㅁ", "ㅇ": "ㅇ"}
TENSE = {"ㄱ": "ㄲ", "ㄷ": "ㄸ", "ㅂ": "ㅃ", "ㅅ": "ㅆ", "ㅈ": "ㅉ"}
ASPIRATE = {"ㄱ": "ㅋ", "ㄷ": "ㅌ", "ㅂ": "ㅍ", "ㅈ": "ㅊ"}


def pronounce_word(word):
    """[(첫소리, 모음, 받침)] — 발음대로. 받침은 대표음(ㄱㄴㄷㄹㅁㅂㅇ) 또는 ''."""
    syl = [list(jamo(c)) for c in word if "가" <= c <= "힣"]
    for i in range(len(syl) - 1):
        cur, nxt = syl[i], syl[i + 1]
        coda, onset = cur[2], nxt[0]
        if not coda:
            continue
        if onset == "ㅇ":  # 연음 (ㅎ 받침은 떨어진다)
            if coda in DOUBLE:
                first, second = DOUBLE[coda]
                cur[2] = first
                nxt[0] = "" if second == "ㅎ" else second
            elif coda == "ㅎ":
                cur[2] = ""
            elif coda == "ㅇ":
                pass
            else:
                cur[2] = ""
                nxt[0] = coda
            if nxt[0] in ("ㄷ", "ㅌ") and nxt[1] == "ㅣ":  # 구개음화
                nxt[0] = "ㅈ" if nxt[0] == "ㄷ" else "ㅊ"
            continue
        if coda == "ㅎ" or (coda in DOUBLE and DOUBLE[coda][1] == "ㅎ"):  # ㅎ + ㄱㄷㅈ → 거센소리
            keep = DOUBLE[coda][0] if coda in DOUBLE else ""
            if onset in ASPIRATE:
                cur[2] = keep; nxt[0] = ASPIRATE[onset]; continue
            if onset == "ㄴ":
                cur[2] = keep or "ㄴ"; continue
            cur[2] = keep; continue
        if onset == "ㅎ" and coda in ("ㄴ", "ㄹ", "ㅁ", "ㅇ"):  # 울림소리 뒤 ㅎ은 실제 말에서 떨어진다(말해→마래)
            nxt[0] = "" if coda == "ㅇ" else coda
            cur[2] = "" if coda != "ㅇ" else "ㅇ"
            continue
        base = DOUBLE[coda][0] if coda in DOUBLE else coda
        if coda in ("ㄺ",): base = "ㄱ"
        if coda in ("ㄻ",): base = "ㅁ"
        if coda in ("ㄿ",): base = "ㅂ"
        rep = NEUTRAL.get(base, base)
        if onset == "ㅎ" and rep in ASPIRATE:  # 받침 + ㅎ → 거센소리
            cur[2] = ""; nxt[0] = ASPIRATE[rep]; continue
        if rep in ("ㄱ", "ㄷ", "ㅂ") and onset in ("ㄴ", "ㅁ"):  # 비음화
            rep = {"ㄱ": "ㅇ", "ㄷ": "ㄴ", "ㅂ": "ㅁ"}[rep]
        elif rep in ("ㄱ", "ㄷ", "ㅂ") and onset == "ㄹ":
            rep = {"ㄱ": "ㅇ", "ㄷ": "ㄴ", "ㅂ": "ㅁ"}[rep]; nxt[0] = "ㄴ"
        elif rep in ("ㅁ", "ㅇ") and onset == "ㄹ":
            nxt[0] = "ㄴ"
        elif (rep == "ㄴ" and onset == "ㄹ") or (rep == "ㄹ" and onset == "ㄴ"):  # 유음화
            rep = "ㄹ"; nxt[0] = "ㄹ"
        elif rep in ("ㄱ", "ㄷ", "ㅂ") and onset in TENSE:  # 경음화
            nxt[0] = TENSE[onset]
        cur[2] = rep
    for s in syl:
        if s[2]:
            base = DOUBLE[s[2]][0] if s[2] in DOUBLE else s[2]
            if s[2] in ("ㄺ",): base = "ㄱ"
            if s[2] in ("ㄻ",): base = "ㅁ"
            if s[2] in ("ㄿ",): base = "ㅂ"
            s[2] = NEUTRAL.get(base, base)
        if s[0] in ("ㄷ", "ㅌ") and s[1] == "ㅣ":
            pass
    return syl


def phonemes(text):
    """[(어절, [음소...]), ...] — 표준 발음 기준."""
    words = []
    for word in text.split():
        ph = []
        for o, v, c in pronounce_word(word):
            if o and ONSET.get(o): ph.append(ONSET[o])
            ph.append(VOWEL[v])
            if c: ph.append({"ㄱ": "k", "ㄴ": "N", "ㄷ": "t", "ㄹ": "L", "ㅁ": "M", "ㅂ": "p", "ㅇ": "NG"}[c])
        if ph:
            words.append((word, ph))
    return words


# ── 모델 ─────────────────────────────────────────────────────────────────────
@lru_cache(maxsize=1)
def model():
    proc = Wav2Vec2Processor.from_pretrained(MODEL, revision=REVISION)
    m = Wav2Vec2ForCTC.from_pretrained(MODEL, revision=REVISION).eval()
    return proc, m


class TooLong(ValueError):
    """푼 길이가 RAW_SECONDS 를 넘거나, 소리 없는 앞뒤를 잘라 낸 뒤에도 MAX_SECONDS 보다 긴 녹음."""


class Unreadable(ValueError):
    """소리로 풀 수 없는 파일."""


def _read(path):
    """soundfile 로 읽는다. 푼 크기를 먼저 보고, 너무 크면 읽지 않는다."""
    info = sf.info(str(path))
    if info.duration > RAW_SECONDS or info.frames * info.channels > RAW_SAMPLES:
        raise TooLong(f"{info.duration:.1f}s, {info.channels}ch, {info.samplerate}Hz")
    return sf.read(str(path), dtype="float32", always_2d=True)


def load(path):
    """16kHz 모노 파형. m4a 등 soundfile 이 못 읽는 형식은 ffmpeg 로 wav 로 바꿔 읽는다. 다시 보내도 같은 까닭으로 못 읽으면
    TooLong·Unreadable 이다."""
    try:
        data, sr = _read(path)
    except sf.LibsndfileError:
        with tempfile.NamedTemporaryFile(suffix=".wav") as tmp:
            # 한도를 1초 넘긴 데서 멈춘다 — 그보다 긴 녹음은 어차피 받지 않는다.
            try:
                subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(path), "-t", str(RAW_SECONDS + 1),
                                "-ac", "1", "-ar", "16000", tmp.name], check=True, timeout=60)
                data, sr = _read(tmp.name)
            except (subprocess.SubprocessError, sf.LibsndfileError) as failure:
                raise Unreadable(str(failure)) from failure
    wav = torch.from_numpy(data.mean(1))
    if sr != 16000:
        wav = torchaudio.functional.resample(wav, sr, 16000)
    return wav


# ── 규칙 ─────────────────────────────────────────────────────────────────────
FAMILY = {}
for _fam in (("G", "Kh", "GG", "k"), ("D", "Th", "DD", "t"), ("B", "Ph", "BB", "p"), ("J", "CHh", "JJ"), ("S", "SS"), ("L", "R"), ("E", "iE")):
    for _x in _fam:
        FAMILY[_x] = _fam[0]
fam = lambda p: FAMILY.get(p, p)
VOWELS = set("A E EO EU I O U iA iE iEO iO iU oA oE uEO uI euI".split())
JAMO = {"G": "ㄱ", "GG": "ㄲ", "Kh": "ㅋ", "k": "ㄱ", "N": "ㄴ", "D": "ㄷ", "DD": "ㄸ", "Th": "ㅌ", "t": "ㄷ", "R": "ㄹ", "L": "ㄹ",
        "M": "ㅁ", "B": "ㅂ", "BB": "ㅃ", "Ph": "ㅍ", "p": "ㅂ", "S": "ㅅ", "SS": "ㅆ", "J": "ㅈ", "JJ": "ㅉ", "CHh": "ㅊ", "H": "ㅎ",
        "NG": "ㅇ", "A": "ㅏ", "E": "ㅔ", "EO": "ㅓ", "EU": "ㅡ", "I": "ㅣ", "O": "ㅗ", "U": "ㅜ", "iA": "ㅑ", "iE": "ㅖ",
        "iEO": "ㅕ", "iO": "ㅛ", "iU": "ㅠ", "oA": "ㅘ", "oE": "ㅙ", "uEO": "ㅝ", "uI": "ㅟ", "euI": "ㅢ"}


# ── 채점 ─────────────────────────────────────────────────────────────────────
# 줄 녹음은 대사를 못 하고 기다린 소리까지 담길 수 있다(앱이 말이 끝날 때까지 녹음한다). 소리 없는 앞뒤를 잘라 내고,
# 그래도 길면 채점하지 않는다 — 문장 전체 GOP(PRON_GOP_WINDOW=0)는 녹음 길이 × 음소 수 × 바꿔 볼 소리 수만큼 정렬을 돌려
# 긴 녹음에서 몇 분씩 걸린다. 구간 GOP 는 줄 길이에 거의 비례한다.
# 한도는 api(PronunciationWorker.MAX_LINE_MS, 원래 길이 1분)와 같다. api 가 1분 넘는 줄을 보내지 않으므로 이 한도는 길이를
# 모르는 줄과 메모리를 지키는 안전판이다. 2GiB·CPU 1.5 컨테이너에서 59초 줄이 35초·메모리 최고 1.77GB 였다(SOMA-1171).
MAX_SECONDS = float(os.environ.get("PRON_MAX_SECONDS", "60"))
# 잘라 내기 전 길이의 한도. 파일은 작아도 풀면 아주 길 수 있어 풀기 전에 본다. 표본 수는 48kHz 스테레오로 그 길이만큼이다.
RAW_SECONDS = MAX_SECONDS * 2
RAW_SAMPLES = int(RAW_SECONDS * 48_000 * 2)
_HOP = 320  # 20ms
_PAD_SECONDS = 0.3


def voiced(wav, sr=16000):
    """소리 있는 구간만 남긴다(앞뒤 0.3초 여유). (잘라 낸 파형, 앞에서 뺀 표본 수). 소리를 못 찾으면 그대로 둔다.

    문턱은 녹음의 바닥 소음(20ms 구간 에너지의 하위 10%)보다 약 10dB 위, 최소 -46dBFS 다."""
    n = len(wav) // _HOP
    if n < 3:
        return wav, 0
    energy = wav[: n * _HOP].reshape(n, _HOP).pow(2).mean(1).sqrt()
    threshold = max(torch.quantile(energy, 0.1).item() * 3.0, 0.005)
    loud = (energy > threshold).nonzero().flatten()
    if len(loud) == 0:
        return wav, 0
    pad = int(_PAD_SECONDS * sr)
    start = max(0, int(loud[0]) * _HOP - pad)
    end = min(len(wav), (int(loud[-1]) + 1) * _HOP + pad)
    return wav[start:end], start


def log_probs(path_or_wav):
    proc, m = model()
    wav = path_or_wav if isinstance(path_or_wav, torch.Tensor) else load(path_or_wav)
    with torch.no_grad():
        inputs = proc(wav.numpy(), sampling_rate=16000, return_tensors="pt")
        return torch.log_softmax(m(inputs.input_values).logits[0], -1)


def _sequence(words, vocab):
    """(음소열, 음소마다 어절 자리, 음소마다 음절 자리). 어절 사이의 빈칸은 두 자리가 모두 None 이다."""
    seq, owner, syl = [], [], []
    for wi, (word, ph) in enumerate(words):
        if wi:
            seq.append(vocab["|"]); owner.append(None); syl.append(None)
        for si, (o, _, c) in enumerate(pronounce_word(word)):
            syl.extend([si] * ((1 if (o and ONSET.get(o)) else 0) + 1 + (1 if c else 0)))
        for p in ph:
            seq.append(vocab[p]); owner.append(wi)
    return seq, owner, syl


def gop(logp, seq, owner, spans):
    """음소마다 (lpr, 가장 그럴듯한 다른 음소) — 대본 음소와 다른 음소를 견준다. 빈칸은 None 이다.

    spans: 음소마다 녹음의 어느 순간인지(_align). 녹음이 음소열보다 짧아 맞추지 못했으면 None 이다."""
    proc, _ = model()
    vocab = proc.tokenizer.get_vocab()
    inv = {v: k for k, v in vocab.items()}
    blank = proc.tokenizer.pad_token_id
    phones = [k for k in vocab if k not in ("[PAD]", "[UNK]", "|") and not k.startswith(("{", "<"))]
    alts = lambda p: [q for q in phones if q != p and fam(q) != fam(p)]
    if GOP_WINDOW <= 0:
        lprs = _gop_sentence(logp, seq, owner, inv, vocab, blank, alts)
    elif spans is None:
        # 어느 소리도 견줄 수 없어 모두 0 으로 둔다(문장 전체로 견줘도 같은 값이다).
        lprs = {j: (0.0, alts(inv[tok])[0]) for j, tok in enumerate(seq) if owner[j] is not None}
    else:
        lprs = _gop_windowed(logp, seq, owner, inv, vocab, blank, alts, spans)
    return [None if owner[j] is None else lprs[j] for j in range(len(seq))]


def _ctc_scores(logp, variants, blank, zero_infinity):
    """같은 프레임 logp 에 대해 음소열 여러 개의 log P. 못 맞추는 열은 -inf(zero_infinity=False 일 때)."""
    T = logp.shape[0]
    lens = torch.tensor([len(v) for v in variants])
    tgt = torch.full((len(variants), int(lens.max())), blank, dtype=torch.long)
    for i, v in enumerate(variants):
        tgt[i, :len(v)] = torch.tensor(v)
    with torch.no_grad():
        nll = F.ctc_loss(logp.unsqueeze(1).expand(T, len(variants), logp.shape[-1]), tgt,
                         torch.full((len(variants),), T, dtype=torch.long), lens, blank=blank, reduction="none",
                         zero_infinity=zero_infinity)
    return [-float(x) for x in nll]


def _gop_sentence(logp, seq, owner, inv, vocab, blank, alts):
    """음소마다 (lpr, 가장 그럴듯한 다른 음소) — 녹음 전체와 문장 전체로 비교한다(PRON_GOP_WINDOW=0)."""
    variants, meta = [seq], [None]
    for j, tok in enumerate(seq):
        if owner[j] is None:
            continue
        for q in alts(inv[tok]):
            v = seq.copy(); v[j] = vocab[q]
            variants.append(v); meta.append((j, q))
    scores = _ctc_scores(logp, variants, blank, zero_infinity=True)
    best = {}
    for i in range(1, len(variants)):
        j, q = meta[i]
        if scores[i] > best.get(j, (-1e9, ""))[0]:
            best[j] = (scores[i], q)
    return {j: (scores[0] - s, q) for j, (s, q) in best.items()}


def _window(spans, j, frames, width=None):
    """음소 j 를 비교할 범위 (음소 a:b, 프레임 f0:f1 포함). 앞뒤 width 개 음소와, 그 바깥 음소 사이의 빈 프레임까지 넣는다."""
    width = GOP_WINDOW if width is None else width
    a, b = max(0, j - width), min(len(spans), j + width + 1)
    f0 = spans[a - 1][1] + 1 if a > 0 else 0
    f1 = spans[b][0] - 1 if b < len(spans) else frames - 1
    return a, b, f0, f1


def _gop_windowed(logp, seq, owner, inv, vocab, blank, alts, spans):
    """음소마다 (lpr, 가장 그럴듯한 다른 음소) — 그 음소 앞뒤 구간 안에서만 비교한다."""
    out = {}
    for j, tok in enumerate(seq):
        if owner[j] is None:
            continue
        a, b, f0, f1 = _window(spans, j, logp.shape[0])
        base_seq = seq[a:b]
        qs = alts(inv[tok])
        variants = [base_seq]
        for q in qs:
            v = base_seq.copy(); v[j - a] = vocab[q]
            variants.append(v)
        scores = _ctc_scores(logp[f0:f1 + 1], variants, blank, zero_infinity=False)
        best_s, best_q = max(((s, q) for s, q in zip(scores[1:], qs) if s != float("-inf")),
                             default=(float("-inf"), qs[0] if qs else inv[tok]))
        out[j] = (scores[0] - best_s if best_s != float("-inf") else 0.0, best_q)
    return out


# ── 대본 정리: 지문 괄호를 지우고 숫자를 한글 읽기로 바꾼다(SOMA-606 실험의 rescore.py) ─────────────
SINO = "영일이삼사오육칠팔구"
NATIVE = {1: "한", 2: "두", 3: "세", 4: "네", 5: "다섯", 6: "여섯", 7: "일곱", 8: "여덟", 9: "아홉", 10: "열", 11: "열한", 12: "열두",
          13: "열세", 14: "열네", 15: "열다섯", 16: "열여섯", 17: "열일곱", 18: "열여덟", 19: "열아홉", 20: "스무"}
COUNTERS = ("개", "명", "시", "살", "마리", "번째", "잔", "병", "가지", "달", "군데", "장", "권", "대")


def _sino_small(n):
    s = ""
    for v, u in ((1000, "천"), (100, "백"), (10, "십")):
        q, n = divmod(n, v)
        if q:
            s += ("" if q == 1 else SINO[q]) + u
    if n:
        s += SINO[n]
    return s


def sino(n):
    if n == 0:
        return "영"
    out = ""
    for unit_val, unit in ((10 ** 8, "억"), (10 ** 4, "만")):
        if n >= unit_val:
            q, n = divmod(n, unit_val)
            out += _sino_small(q) + unit
    return out + _sino_small(n)


def num2kor(text):
    """60개→육십개가 아니라 1~20 뒤에 개·명·시 같은 단위가 오면 고유어(6시→여섯시), 나머지는 한자어(600억→육백억)."""
    def rep(m):
        n = int(m.group(1).replace(",", ""))
        after = text[m.end():m.end() + 2]
        if 0 < n <= 20 and after.startswith(COUNTERS):
            return NATIVE[n]
        return sino(n)
    return re.sub(r"(\d[\d,]*)", rep, text)


def strip_directions(text):
    return re.sub(r"\([^)]*\)", " ", text)


def normalize(text):
    return re.sub(r"\s+", " ", num2kor(strip_directions(text))).strip()


def number_words(text):
    """숫자가 든 어절의 자리 — 읽는 법이 갈려(육십/예순) 짚지 않는다. phonemes() 가 버리는 어절은 세지 않는다."""
    words = [w for w in strip_directions(text).split() if re.search(r"[가-힣0-9]", w)]
    return {i for i, w in enumerate(words) if re.search(r"\d", w)}


# ── 음소 시간 정렬(align.py): 음소마다 음절 자리와 시작·끝 시각 ─────────────────────────────────
FRAME_SECONDS = 0.02


def _align(logp, seq, blank):
    ali, _ = torchaudio.functional.forced_align(logp.unsqueeze(0), torch.tensor([seq]), blank=blank)
    ali = ali[0].tolist()
    spans = [[None, None] for _ in seq]
    ti, prev = -1, blank
    for f, lab in enumerate(ali):
        if lab != blank and (lab != prev or prev == blank):
            ti += 1
        if lab != blank and ti < len(seq):
            if spans[ti][0] is None:
                spans[ti][0] = f
            spans[ti][1] = f
        prev = lab
    return spans


def _edit_distance(a, b):
    """음소 가족(fam) 단위 편집 거리."""
    d = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        prev, d[0] = d[0], i
        for j in range(1, len(b) + 1):
            cur = d[j]
            d[j] = min(d[j] + 1, d[j - 1] + 1, prev + (fam(a[i - 1]) != fam(b[j - 1])))
            prev = cur
    return d[len(b)]


def script_match(logp, seq):
    """모델이 녹음에서 바로 알아들은 음소열(CTC 최댓값 경로)이 대본 음소열과 얼마나 같은지(0~1).

    앱 받아쓰기가 잘리거나 숫자로 적혀도 대본대로 읽었는지를 녹음으로 다시 보는 데 쓴다(api PronunciationRules)."""
    proc, _ = model()
    vocab = proc.tokenizer.get_vocab()
    inv = {v: k for k, v in vocab.items()}
    skip = {proc.tokenizer.pad_token_id, vocab["|"]}
    expected = [inv[t] for t in seq if t not in skip]
    if not expected:
        return None
    heard, last = [], None
    for t in logp.argmax(-1).tolist():
        if t != last and t not in skip and not inv.get(t, "[").startswith(("[", "{", "<")):
            heard.append(inv[t])
        last = t
    return round(max(0.0, 1 - _edit_distance(expected, heard) / len(expected)), 3)


def _ms(since):
    return int((time.perf_counter() - since) * 1000)


def score_line(path, script_text):
    """한 줄 녹음을 채점한다. 어절마다 음소의 lpr·바뀐 소리·음절 자리·시각(ms)을, 어절마다 숫자가 들었는지를 돌려준다.

    timings_ms: 녹음 풀기(decode: ffmpeg·소리 없는 앞뒤 자르기), 모델 계산(model), 음소 비교·시각 정렬·대본 닮음(gop)에 쓴 ms."""
    text = normalize(script_text)
    numw = number_words(script_text)
    proc, _ = model()
    vocab = proc.tokenizer.get_vocab()
    inv = {v: k for k, v in vocab.items()}
    blank = proc.tokenizer.pad_token_id
    started = time.perf_counter()
    wav, offset = voiced(load(path))
    decode_ms = _ms(started)
    if len(wav) / 16000 > MAX_SECONDS:
        raise TooLong(f"{len(wav) / 16000:.1f}s > {MAX_SECONDS:.0f}s")
    offset_ms = int(offset * 1000 / 16000)
    started = time.perf_counter()
    logp = log_probs(wav)
    model_ms = _ms(started)
    started = time.perf_counter()
    words = phonemes(text)
    seq, owner, syl = _sequence(words, vocab)
    spans = None
    if seq:
        try:
            spans = _align(logp, seq, blank)
        except Exception:  # 녹음이 음소열보다 짧으면 정렬이 안 된다 — 시각도 비운다
            pass
    lprs = gop(logp, seq, owner, spans)
    out_words = [{"index": i, "word": w, "number": i in numw, "phones": []} for i, (w, _) in enumerate(words)]
    for j, o in enumerate(owner):
        if o is None:
            continue
        lpr, alt = lprs[j]
        ph = inv[seq[j]]
        s0, s1 = spans[j] if spans else (None, None)
        out_words[o]["phones"].append({
            "expected": JAMO.get(ph, ph), "heard": JAMO.get(alt, alt), "lpr": round(lpr, 2),
            "vowel": ph in VOWELS, "syllable": syl[j],
            "start_ms": None if s0 is None else offset_ms + int(s0 * FRAME_SECONDS * 1000),
            "end_ms": None if s0 is None else offset_ms + int(((s1 if s1 is not None else s0) + 1) * FRAME_SECONDS * 1000),
        })
    match = script_match(logp, seq)
    timings = {"decode": decode_ms, "model": model_ms, "gop": _ms(started)}
    return {"scored_text": text, "words": out_words, "script_match": match, "timings_ms": timings}
