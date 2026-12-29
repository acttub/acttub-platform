package com.acttub.actingapi.reading.reading.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 리딩 발음 보고서 규칙(SOMA-606, 실험) — 줄마다 받은 채점 결과(apps/pron)와 받아쓴 글로 보고서를 만든다. 채점 서비스는 음소마다
 * 원래 값(대본 소리·들린 소리·lpr)만 주고, 어느 소리를 짚을지는 여기서 정한다({@link #flagged}, SOMA-1171).
 *
 * <p>보고서는 세 부분이다(10/21 시안 v4 — 소리 목록이 아니라 전달 중심):
 * <ol>
 *   <li>전체 진단 — 대본대로 읽은 줄에서 또렷하게 들린 소리의 비율.</li>
 *   <li>다르게 알아들을 수 있는 말 — 대본대로 읽은 줄인데 받아쓰기가 다른 말로 적은 어절.</li>
 *   <li>자주 보인 습관 하나 — 같은 소리가 같은 소리로 바뀐 것(예: ㅓ→ㅗ)이 {@link #HABIT_MAX_LPR} 이하로 2번 이상일 때만.
 *       표시 분류는 그 소리의 자리(자음 첫소리·받침·모음)다.</li>
 * </ol>
 *
 * <p>빼는 것: 받아쓴 글이 없거나 대본과 자모 유사도가 {@link #MIN_LINE_SIMILARITY} 보다 낮은 줄(대사를 바꿔 말했거나
 * 건너뜀 — 발음 문제로 잡으면 안 된다), 감탄사, 숫자가 든 어절(읽는 법이 갈린다), 말끝 '-고요'의 ㅗ→ㅜ(구어 '-구요').
 * 빠진 줄은 모두 까닭({@link SkipReason})과 함께 남긴다 — 조용히 빠지는 줄이 없다(SOMA-1171).
 * 한 어절에서는 lpr 이 가장 낮은 소리 하나만 센다. 정확도는 검증되지 않았다 — 표시 문구가 단정하지 않게 한다.
 */
public final class PronunciationRules {
    public static final double MIN_LINE_SIMILARITY = 0.8;
    /** 받아쓴 어절이 대본 어절과 이보다 덜 닮았으면 '다르게 알아들을 수 있는 말'이다. */
    public static final double MISHEARD_SIMILARITY = 0.8;
    public static final int MAX_MISHEARD = 3;
    public static final int MIN_HABIT_COUNT = 2;
    /**
     * 짚을 만큼 다른 소리 — lpr(대본대로 읽은 소리 − 가장 그럴듯한 다른 소리의 로그 확률)이 이보다 낮다. 줄 색 표시(주황)도 짚힌
     * 소리로 칠한다. 같은 배우가 같은 줄을 두 번 읽은 2,419어절에서 -3 아래로 짚힌 어절이 다시 읽어도 짚힌 비율은 52~60%(아무 어절
     * 28%)였고, 문턱을 -5·-7·-9로 올려도 거의 오르지 않았다(10/22). 그래서 강도로 빨강을 정하지 않고, 주황만 이 문턱으로 칠한다.
     */
    public static final double FLAG_MAX_LPR = -3.0;
    /** 정답 낭독에서만 나오던 자연스러운 변이(대본 소리→들린 소리) — 짚지 않는다. */
    private static final Set<String> TOLERATED = Set.of("ㄹ→ㅎ", "ㅕ→ㅛ", "ㄲ→ㄸ", "ㅡ→ㅔ");
    /**
     * ㅘ·ㅙ·ㅝ·ㅟ·ㅢ 는 표준 발음 낭독(맥 합성 음성 40줄 + Zeroth 공개 낭독 37줄)에서도 12~33% 를 짚었다. ㅢ→ㅣ(희망→히망),
     * ㅙ→ㅔ 처럼 표준 발음이 원래 그렇게 나는 경우도 있다. 이 모델로는 가를 수 없어 짚지 않는다.
     */
    private static final Set<String> DIPHTHONGS = Set.of("ㅘ", "ㅙ", "ㅝ", "ㅟ", "ㅢ");
    /** 모음과 함께 울림소리다. 그 뒤의 ㅎ은 실제 말에서 약해져(말해→마래) 짚지 않는다. */
    private static final Set<String> SONORANT_CONSONANTS = Set.of("ㄴ", "ㅁ", "ㄹ", "ㅇ");
    public static final int MAX_MARKS_PER_LINE = 2;
    /** 채점하는 대사의 글자 수 상한. 채점 서비스의 {@code MAX_TEXT}(apps/pron)와 같다. 받아쓴 글도 이보다 길면 견주지 않는다. */
    public static final int TEXT_MAX = LineMatch.INPUT_MAX;
    /**
     * 습관으로 셀 만큼 확실히 다른 소리. 표준 발음 낭독 77줄로 6줄 리딩을 2,000번 뽑아 보니, 짚힌 소리를 자리(첫소리·받침·모음)로만
     * 묶으면 79~91% 리딩에서 가짜 습관이 나왔고, 같은 소리 쌍 + 이 문턱이면 약 4% 였다.
     */
    public static final double HABIT_MAX_LPR = -5.0;
    /**
     * 앱 받아쓰기로는 대본과 달라 보여도(잘림·숫자 표기) 채점 모델이 들은 소리가 대본과 이만큼 같으면 대본대로 읽은 줄로
     * 쓴다. 표준 발음 낭독(합성 음성·Zeroth 공개 낭독)과 반만 읽은·다른 줄을 읽은 경우로 정했다 — PR 본문 참고.
     */
    public static final double MIN_SCRIPT_MATCH = 0.7;
    private static final Set<String> INTERJECTIONS = Set.of(
            "아", "어", "오", "음", "으", "흠", "하", "허", "에", "예", "네", "응", "와", "헐", "아니", "어머", "엥", "쩝", "휴", "후");

    private PronunciationRules() {
    }

    /** 채점 서비스가 준 음소 하나. {@code vowel} 은 대본 소리가 모음인가다. */
    public record Phone(String expected, String heard, double lpr, boolean vowel, Integer syllable,
            Integer startMs, Integer endMs) {
    }

    public record Word(int index, String word, boolean number, List<Phone> phones) {
    }

    /**
     * @param scriptMatch 채점 모델이 녹음에서 직접 알아들은 소리가 대본 소리와 얼마나 같은지(0~1). 앱 받아쓰기가 잘렸을 때
     *                    대본대로 읽었는지를 이것으로 다시 본다. 옛 채점 서비스는 주지 않는다({@code null}).
     */
    public record ScoredLine(String scoredText, List<Word> words, Double scriptMatch) {
        public ScoredLine(String scoredText, List<Word> words) {
            this(scoredText, words, null);
        }
    }

    /**
     * @param transcript 앱이 받아쓴 글. 없으면 {@code null}
     * @param skip 채점하지 않은 줄({@code scored} 가 {@code null})의 까닭
     */
    public record LineInput(int lineNo, UUID lineId, String scriptText, String transcript, ScoredLine scored, SkipReason skip) {
        /** 채점하지 않은 줄은 받아쓴 글이 없으면 {@link SkipReason#NO_TRANSCRIPT}, 있으면 {@link SkipReason#SCORING_FAILED} 다. */
        public LineInput(int lineNo, UUID lineId, String scriptText, String transcript, ScoredLine scored) {
            this(lineNo, lineId, scriptText, transcript, scored, scored != null ? null
                    : transcript == null || transcript.isBlank() ? SkipReason.NO_TRANSCRIPT : SkipReason.SCORING_FAILED);
        }
    }

    /** 보고서에서 줄이 빠진 까닭. */
    public enum SkipReason {
        /** 앱이 받아쓴 글이 없다(말하지 않았거나 받아쓰기가 비었다). */
        NO_TRANSCRIPT,
        /** 녹음이나 대사가 너무 길다 — 원래 녹음이 1분을 넘거나, 대사가 {@link #TEXT_MAX}자를 넘거나, 채점 서비스가 소리 없는 앞뒤를 잘라 내고도 길다고 거절했다. */
        TOO_LONG,
        /** 녹음을 받지 못했거나 채점 서비스가 답하지 못했다. */
        SCORING_FAILED,
        /** 한 보고서에서 채점하는 줄 수를 넘었다. */
        OVER_LIMIT,
        /** 대본과 다르게 읽었다 — 받아쓴 글도, 채점 모델이 들은 소리도 대본과 덜 닮았다. */
        OFF_SCRIPT
    }

    public record SkippedLine(int lineNo, SkipReason reason) {
    }

    public enum Habit {
        ONSET("자음 첫소리가 흐려요"), CODA("받침 소리가 흐려요"), VOWEL("모음이 다르게 들려요");

        private final String label;

        Habit(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Summary(int sounds, int clearSounds, double clearRatio, int linesUsed, int linesSkipped) {
    }

    public record Misheard(int lineNo, String word, String heard, Integer startMs, Integer endMs) {
    }

    public record Example(int lineNo, String word, String expected, String heard, double lpr, Integer startMs, Integer endMs) {
    }

    public record HabitItem(Habit habit, String label, int count, List<Example> examples) {
    }

    /** 줄 안에서 색을 칠할 어절(10/22 시안 v6 — 주황). {@code index}는 채점 어절 순서다. */
    public record Mark(int index, String word, double lpr, Integer startMs, Integer endMs, PronunciationAdvice.Detail detail) {
        public Mark(int index, String word, double lpr, Integer startMs, Integer endMs) {
            this(index, word, lpr, startMs, endMs, null);
        }
    }

    /**
     * 대본대로 읽은 줄과 그 줄에서 칠할 어절(최대 {@link #MAX_MARKS_PER_LINE}개, lpr 낮은 순).
     *
     * @param lineId 대본의 그 줄. 보고서 JSON 에는 {@code line_id} 로 적는다. 앱이 이 줄의 녹음을 찾는다. 2026-12-25 이전 보고서에는 없다.
     * @param sounds 이 줄에서 센 소리 수(전체 진단의 {@link Summary#sounds()}와 같은 규칙) — 줄 점수의 분모.
     * @param clearSounds 그중 또렷하게 들린 소리 수. 11/2 이전 보고서에는 둘 다 없다.
     */
    public record MarkedLine(int lineNo, UUID lineId, String text, List<Mark> marks, int sounds, int clearSounds) {
    }

    /**
     * @param lines 대본대로 읽은 줄 전부(칠할 어절이 없으면 빈 목록) — 앱이 줄별 색 표시를 그린다. 옛 보고서에는 없다.
     * @param skippedReasons {@code skippedLines} 의 줄마다 빠진 까닭, 같은 순서. 11/26 이전 보고서에는 없다.
     */
    public record Report(Summary summary, List<Misheard> misheard, HabitItem habit, List<Integer> skippedLines,
            List<MarkedLine> lines, List<SkippedLine> skippedReasons) {
        /** 쓸 수 있는 줄이 하나도 없으면 보고서를 내지 않는다(skipped). */
        public boolean empty() {
            return summary.linesUsed() == 0;
        }
    }

    public static Report build(List<LineInput> lines) {
        int sounds = 0;
        int clear = 0;
        List<Integer> skipped = new ArrayList<>();
        List<SkippedLine> reasons = new ArrayList<>();
        List<Misheard> misheard = new ArrayList<>();
        List<Misheard> soundHeard = new ArrayList<>();
        Map<String, List<Example>> habits = new LinkedHashMap<>();
        Map<String, Habit> habitKinds = new LinkedHashMap<>();
        int used = 0;
        List<MarkedLine> marked = new ArrayList<>();
        for (LineInput line : lines) {
            Use use = line.scored() == null ? Use.NO : use(line);
            if (use == Use.NO) {
                skipped.add(line.lineNo());
                reasons.add(new SkippedLine(line.lineNo(), line.scored() == null ? line.skip()
                        : clean(line.transcript()).isEmpty() ? SkipReason.NO_TRANSCRIPT : SkipReason.OFF_SCRIPT));
                continue;
            }
            used += 1;
            int lineSounds = sounds;
            int lineClear = clear;
            List<Mark> marks = new ArrayList<>();
            Map<Mark, String> heardOf = new LinkedHashMap<>();
            for (Word word : line.scored().words()) {
                if (excluded(word)) {
                    continue;
                }
                Phone worst = null;
                List<Phone> phones = word.phones();
                for (int at = 0; at < phones.size(); at += 1) {
                    Phone phone = phones.get(at);
                    sounds += 1;
                    boolean counts = flagged(word, at) && !informalGoyo(word, phone);
                    if (!counts) {
                        clear += 1;
                    } else if (worst == null || phone.lpr() < worst.lpr()) {
                        worst = phone;
                    }
                }
                if (worst != null) {
                    Heard heard = heard(word, worst);
                    PronunciationAdvice.Detail detail = heard == null ? null : PronunciationAdvice.of(clean(word.word()),
                            heard.word(), heard.slot(), worst.expected(), worst.heard(), heard.syllable(), heard.open());
                    Mark mark = new Mark(word.index(), clean(word.word()), worst.lpr(), wordStart(word), wordEnd(word), detail);
                    marks.add(mark);
                    if (heard != null) {
                        heardOf.put(mark, detail != null ? detail.sentence() : "'" + heard.word() + "'처럼 들렸어요");
                    }
                }
                if (worst != null && worst.lpr() <= HABIT_MAX_LPR) {
                    String pair = worst.expected() + "→" + worst.heard();
                    habitKinds.putIfAbsent(pair, habitOf(word, worst));
                    habits.computeIfAbsent(pair, h -> new ArrayList<>()).add(new Example(
                            line.lineNo(), clean(word.word()), worst.expected(), worst.heard(), worst.lpr(),
                            wordStart(word), wordEnd(word)));
                }
            }
            List<Mark> shown = marks.stream()
                    .sorted(Comparator.comparingDouble(Mark::lpr))
                    .limit(MAX_MARKS_PER_LINE)
                    .sorted(Comparator.comparingInt(Mark::index))
                    .toList();
            marked.add(new MarkedLine(line.lineNo(), line.lineId(), line.scriptText(), shown, sounds - lineSounds, clear - lineClear));
            // 칠한 어절마다 그 소리를 들린 소리로 바꿔 읽은 말을 붙인다 — 어절 안 어느 소리가 어떻게 들렸는지 보이게.
            for (Mark mark : shown) {
                String heardWord = heardOf.get(mark);
                if (heardWord != null) {
                    soundHeard.add(new Misheard(line.lineNo(), mark.word(), heardWord, mark.startMs(), mark.endMs()));
                }
            }
            if (use == Use.TRANSCRIPT) {
                // 받아쓰기가 잘린 줄은 받아쓰기와 대본의 차이가 발음 때문이 아니다.
                misheard.addAll(misheard(line));
            }
        }
        HabitItem habit = habits.entrySet().stream()
                .filter(e -> e.getValue().size() >= MIN_HABIT_COUNT)
                .max(Comparator.comparingInt(e -> e.getValue().size()))
                .map(e -> new HabitItem(habitKinds.get(e.getKey()), habitKinds.get(e.getKey()).label(), e.getValue().size(),
                        e.getValue().stream().sorted(Comparator.comparingDouble(Example::lpr)).limit(3).toList()))
                .orElse(null);
        double ratio = sounds == 0 ? 0 : Math.round(clear * 1000.0 / sounds) / 1000.0;
        return new Report(new Summary(sounds, clear, ratio, used, skipped.size()),
                mergeHeard(soundHeard, misheard), habit, skipped, marked, reasons);
    }

    /** 줄을 쓰는 근거. {@code TRANSCRIPT}: 받아쓰기가 대본과 닮음. {@code AUDIO}: 받아쓰기는 다르지만 들은 소리가 대본과 같음. */
    enum Use { NO, TRANSCRIPT, AUDIO }

    static Use use(LineInput line) {
        String heard = line.transcript() == null ? "" : clean(line.transcript());
        if (heard.isEmpty()) {
            return Use.NO;
        }
        String script = clean(line.scored().scoredText() != null ? line.scored().scoredText() : line.scriptText());
        // 두 글자 수의 곱만큼 걸린다. 상한을 넘으면 받아쓴 글은 보지 않고 들은 소리로만 정한다.
        if (script.length() <= TEXT_MAX && line.transcript().length() <= TEXT_MAX) {
            for (String reading : KoreanNumbers.readings(line.transcript())) {
                if (similarity(script, clean(reading)) >= MIN_LINE_SIMILARITY) {
                    return Use.TRANSCRIPT;
                }
            }
        }
        Double match = line.scored().scriptMatch();
        return match != null && match >= MIN_SCRIPT_MATCH ? Use.AUDIO : Use.NO;
    }

    /**
     * 짚을 소리인가. lpr 이 {@link #FLAG_MAX_LPR} 보다 낮고 모음↔모음·자음↔자음으로 바뀐 것만 짚는다. 숫자가 든 어절(읽는 법이
     * 갈린다), 울림소리 뒤 ㅎ, 자연스러운 변이({@link #TOLERATED}), 이중 모음({@link #DIPHTHONGS})은 짚지 않는다.
     * 채점 서비스(apps/pron)가 정하던 것을 그대로 옮겼다 — 옛 채점 서비스가 보내는 {@code flagged} 는 읽지 않는다.
     */
    static boolean flagged(Word word, int at) {
        Phone phone = word.phones().get(at);
        if (word.number() || !(phone.lpr() < FLAG_MAX_LPR)) {
            return false;
        }
        if ("ㅎ".equals(phone.expected()) && at > 0 && sonorant(word.phones().get(at - 1))) {
            return false;
        }
        if (TOLERATED.contains(phone.expected() + "→" + phone.heard()) || DIPHTHONGS.contains(phone.expected())) {
            return false;
        }
        return phone.vowel() == vowel(phone.heard());
    }

    private static boolean sonorant(Phone phone) {
        return phone.vowel() || SONORANT_CONSONANTS.contains(phone.expected());
    }

    /** 채점 서비스가 준 소리(자모 하나)가 모음인가. 자모로 옮기지 못한 소리는 자음으로 본다. */
    private static boolean vowel(String jamo) {
        return jamo != null && jamo.length() == 1 && VOWELS.indexOf(jamo) >= 0;
    }

    static boolean excluded(Word word) {
        String w = clean(word.word());
        return word.number() || w.isEmpty() || INTERJECTIONS.contains(w);
    }

    /** '있고요'의 ㅗ→ㅜ 처럼 말끝 '-고요'를 '-구요'로 말한 것은 일상 말투다. */
    static boolean informalGoyo(Word word, Phone phone) {
        return clean(word.word()).endsWith("고요") && "ㅗ".equals(phone.expected()) && "ㅜ".equals(phone.heard());
    }

    /** 음절 안에서 모음 앞의 자음은 첫소리, 뒤의 자음은 받침이다. */
    static Habit habitOf(Word word, Phone target) {
        if (target.vowel()) {
            return Habit.VOWEL;
        }
        List<Phone> phones = word.phones();
        int at = phones.indexOf(target);
        for (int i = at + 1; i < phones.size(); i += 1) {
            Phone next = phones.get(i);
            if (!java.util.Objects.equals(next.syllable(), target.syllable())) {
                break;
            }
            if (next.vowel()) {
                return Habit.ONSET;
            }
        }
        return Habit.CODA;
    }

    /** 받아쓰기의 숫자 읽기(원문·한자어·고유어) 가운데 대본과 가장 닮은 것. "29이야"를 "스물아홉이야"로 맞춘다. */
    static String closestReading(LineInput line) {
        String script = clean(line.scored().scoredText() != null ? line.scored().scoredText() : line.scriptText());
        String best = line.transcript();
        double bestSimilarity = -1;
        for (String reading : KoreanNumbers.readings(line.transcript())) {
            double sim = similarity(script, clean(reading));
            if (sim > bestSimilarity) {
                best = reading;
                bestSimilarity = sim;
            }
        }
        return best;
    }

    /** 대본 어절과 받아쓴 어절을 편집 거리로 맞추고, 바뀐 자리 중 덜 닮은 것을 고른다. {@link Use#TRANSCRIPT} 인 줄만 부른다. */
    static List<Misheard> misheard(LineInput line) {
        List<Word> words = line.scored().words().stream().filter(w -> !excluded(w)).toList();
        String[] heard = closestReading(line).trim().split("\\s+");
        int n = words.size();
        int m = heard.length;
        double[][] d = new double[n + 1][m + 1];
        for (int i = 0; i <= n; i += 1) {
            d[i][0] = i;
        }
        for (int j = 0; j <= m; j += 1) {
            d[0][j] = j;
        }
        for (int i = 1; i <= n; i += 1) {
            for (int j = 1; j <= m; j += 1) {
                double sub = 1 - similarity(clean(words.get(i - 1).word()), clean(heard[j - 1]));
                d[i][j] = Math.min(d[i - 1][j - 1] + sub, Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1));
            }
        }
        List<Misheard> out = new ArrayList<>();
        int i = n;
        int j = m;
        while (i > 0 && j > 0) {
            double sim = similarity(clean(words.get(i - 1).word()), clean(heard[j - 1]));
            if (Math.abs(d[i][j] - (d[i - 1][j - 1] + 1 - sim)) < 1e-9) {
                Word w = words.get(i - 1);
                String h = clean(heard[j - 1]);
                if (sim < MISHEARD_SIMILARITY && sim > 0 && !h.isEmpty()) {
                    out.add(0, new Misheard(line.lineNo(), clean(w.word()), h, wordStart(w), wordEnd(w)));
                }
                i -= 1;
                j -= 1;
            } else if (Math.abs(d[i][j] - (d[i - 1][j] + 1)) < 1e-9) {
                i -= 1;
            } else {
                j -= 1;
            }
        }
        return out;
    }

    /**
     * 「다르게 들릴 수 있는 말」 목록. 칠한 어절의 들린 소리(줄마다 최대 {@link #MAX_MARKS_PER_LINE}개)를 먼저 모두 넣고,
     * 받아쓰기가 다른 말로 적은 어절은 같은 줄·같은 어절이 아니면 {@link #MAX_MISHEARD}개까지 더한다. 줄 순서로 둔다.
     */
    static List<Misheard> mergeHeard(List<Misheard> sound, List<Misheard> transcript) {
        List<Misheard> out = new ArrayList<>(sound);
        transcript.stream()
                .filter(t -> sound.stream().noneMatch(s -> s.lineNo() == t.lineNo() && s.word().equals(t.word())))
                .limit(MAX_MISHEARD)
                .forEach(out::add);
        out.sort(Comparator.comparingInt(Misheard::lineNo));
        return List.copyOf(out);
    }

    private static final String ONSETS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String VOWELS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    private static final String CODAS = "ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";

    /** 들린 대로 읽은 말과 짚은 소리가 든 음절(소리 나는 대로), 그 음절의 받침 뺀 소리, 소리 자리. */
    record Heard(String word, String syllable, String open, PronunciationAdvice.Slot slot) {
    }

    /**
     * 어절을 소리 나는 대로 읽되 {@code target} 소리만 들린 소리로 바꾼 말(예: 안녕의 둘째 첫소리 ㄴ이 ㅁ으로 들렸으면 "안명").
     * 채점 소리는 음절마다 [첫소리] 모음 [받침] 순이다. 음절 자리가 없거나 바꾼 소리가 그 자리에 올 수 없으면 {@code null}.
     */
    static Heard heard(Word word, Phone target) {
        if (target.heard() == null || target.heard().isBlank() || target.heard().equals(target.expected())) {
            return null;
        }
        Map<Integer, List<Phone>> bySyllable = new LinkedHashMap<>();
        for (Phone phone : word.phones()) {
            if (phone.syllable() == null) {
                return null;
            }
            bySyllable.computeIfAbsent(phone.syllable(), k -> new ArrayList<>()).add(phone);
        }
        StringBuilder out = new StringBuilder();
        String syllableText = null;
        String openText = null;
        PronunciationAdvice.Slot slot = null;
        for (List<Phone> syllable : bySyllable.values()) {
            int v = -1;
            for (int i = 0; i < syllable.size(); i += 1) {
                if (syllable.get(i).vowel()) {
                    v = i;
                    break;
                }
            }
            if (v < 0 || v > 1 || syllable.size() - v > 2) {
                return null;
            }
            Phone onsetPhone = v == 1 ? syllable.get(0) : null;
            Phone vowelPhone = syllable.get(v);
            Phone codaPhone = syllable.size() - v == 2 ? syllable.get(v + 1) : null;
            Character heardChar = compose(onsetPhone == null ? "ㅇ" : sound(onsetPhone, target), sound(vowelPhone, target),
                    codaPhone == null ? "" : sound(codaPhone, target));
            if (heardChar == null) {
                return null;
            }
            out.append(heardChar);
            if (syllable.contains(target)) {
                String onset = onsetPhone == null ? "ㅇ" : onsetPhone.expected();
                Character full = compose(onset, vowelPhone.expected(), codaPhone == null ? "" : codaPhone.expected());
                Character open = compose(onset, vowelPhone.expected(), "");
                if (full == null || open == null) {
                    return null;
                }
                syllableText = String.valueOf(full);
                openText = String.valueOf(open);
                slot = target == onsetPhone ? PronunciationAdvice.Slot.ONSET
                        : target == vowelPhone ? PronunciationAdvice.Slot.VOWEL : PronunciationAdvice.Slot.CODA;
            }
        }
        return slot == null ? null : new Heard(out.toString(), syllableText, openText, slot);
    }

    private static Character compose(String onset, String vowel, String coda) {
        int o = ONSETS.indexOf(onset);
        int m = VOWELS.indexOf(vowel);
        int c = coda.isEmpty() ? 0 : CODAS.indexOf(coda) + 1;
        if (onset.length() != 1 || vowel.length() != 1 || coda.length() > 1 || o < 0 || m < 0 || (!coda.isEmpty() && c == 0)) {
            return null;
        }
        return (char) (0xAC00 + o * 588 + m * 28 + c);
    }

    private static String sound(Phone phone, Phone target) {
        return phone == target ? target.heard() : phone.expected();
    }

    static Integer wordStart(Word word) {
        return word.phones().stream().map(Phone::startMs).filter(java.util.Objects::nonNull).min(Integer::compare).orElse(null);
    }

    static Integer wordEnd(Word word) {
        return word.phones().stream().map(Phone::endMs).filter(java.util.Objects::nonNull).max(Integer::compare).orElse(null);
    }

    static String clean(String s) {
        return s == null ? "" : s.replaceAll("[^가-힣A-Za-z0-9]", "");
    }

    /** 자모로 풀어 편집 거리로 잰 유사도(0~1). */
    public static double similarity(String a, String b) {
        String x = jamo(a);
        String y = jamo(b);
        int max = Math.max(x.length(), y.length());
        if (max == 0) {
            return 1;
        }
        int[] prev = new int[y.length() + 1];
        int[] cur = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j += 1) {
            prev[j] = j;
        }
        for (int i = 1; i <= x.length(); i += 1) {
            cur[0] = i;
            for (int j = 1; j <= y.length(); j += 1) {
                int cost = x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(prev[j - 1] + cost, Math.min(prev[j] + 1, cur[j - 1] + 1));
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return 1 - (double) prev[y.length()] / max;
    }

    static String jamo(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            int code = c - 0xAC00;
            if (code < 0 || code > 11171) {
                out.append(c);
                continue;
            }
            out.append((char) (0x1100 + code / 588)).append((char) (0x1161 + (code % 588) / 28));
            if (code % 28 != 0) {
                out.append((char) (0x11A7 + code % 28));
            }
        }
        return out.toString();
    }
}
