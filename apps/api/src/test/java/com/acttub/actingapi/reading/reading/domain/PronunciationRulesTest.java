package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Habit;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.HabitItem;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.LineInput;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Phone;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Report;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Word;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Misheard;
import org.junit.jupiter.api.Test;

class PronunciationRulesTest {
    private static final UUID LINE = UUID.randomUUID();

    /**
     * 짚는 기준을 옮기기 전 채점 서비스가 낸 응답({@code pron/pron-responses.json}, SOMA-1171)의 음소마다 {@link PronunciationRules#flagged}
     * 가 그 응답의 {@code flagged} 와 같다. lpr 이 문턱 아래인 소리를 갈래별로 다 담았다 — 짚음, 모음↔자음, 이중 모음, 허용 변이, 숫자,
     * 울림소리 뒤 ㅎ.
     */
    @Test
    void 옮긴_짚는_기준이_옮기기_전_채점_서비스와_음소마다_같다() throws java.io.IOException {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var sessions = mapper.readTree(java.nio.file.Path.of("src/test/resources/pron/pron-responses.json").toFile());
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (var session : sessions) {
            for (var line : session.path("lines")) {
                for (var w : line.path("response").path("words")) {
                    List<Phone> phones = new java.util.ArrayList<>();
                    for (var p : w.path("phones")) {
                        phones.add(new Phone(p.path("expected").asString(), p.path("heard").asString(), p.path("lpr").asDouble(),
                                p.path("vowel").asBoolean(), null, null, null));
                    }
                    Word word = new Word(w.path("index").asInt(), w.path("word").asString(), w.path("number").asBoolean(), phones);
                    for (int at = 0; at < phones.size(); at += 1) {
                        boolean expected = w.path("phones").get(at).path("flagged").asBoolean();
                        assertThat(PronunciationRules.flagged(word, at))
                                .as(session.path("session").asString() + " " + word.word() + " " + phones.get(at)).isEqualTo(expected);
                        if (phones.get(at).lpr() < PronunciationRules.FLAG_MAX_LPR) {
                            kinds.merge(expected ? "flagged" : "not", 1, Integer::sum);
                        }
                    }
                }
            }
        }
        assertThat(kinds).as("문턱 아래 소리 중 짚은 것과 안 짚은 것이 모두 있다").containsOnlyKeys("flagged", "not");
    }

    @Test
    void 울림소리_뒤_ㅎ_허용_변이_이중_모음_모음과_자음_사이_숫자_어절은_짚지_않는다() {
        Word hu = word(0, "오후", ok("ㅗ", true, 0), bad("ㅎ", "ㅋ", -6, false, 1), ok("ㅜ", true, 1));
        Word ha = word(0, "하늘", bad("ㅎ", "ㅍ", -6, false, 0), ok("ㅏ", true, 0));
        assertThat(PronunciationRules.flagged(hu, 1)).as("모음 뒤 ㅎ").isFalse();
        assertThat(PronunciationRules.flagged(ha, 0)).as("어절 첫 ㅎ").isTrue();
        assertThat(PronunciationRules.flagged(word(0, "말해", ok("ㅁ", false, 0), ok("ㅏ", true, 0), ok("ㄹ", false, 0),
                bad("ㅎ", "ㄱ", -6, false, 1)), 3)).as("받침 ㄹ 뒤 ㅎ").isFalse();
        assertThat(PronunciationRules.flagged(word(0, "역", bad("ㅕ", "ㅛ", -6, true, 0)), 0)).as("ㅕ→ㅛ").isFalse();
        assertThat(PronunciationRules.flagged(word(0, "의자", bad("ㅢ", "ㅣ", -6, true, 0)), 0)).as("이중 모음").isFalse();
        assertThat(PronunciationRules.flagged(word(0, "강", bad("ㄱ", "ㅏ", -6, false, 0)), 0)).as("자음→모음").isFalse();
        assertThat(PronunciationRules.flagged(new Word(0, "3시", true, List.of(bad("ㅅ", "ㅈ", -6, false, 0))), 0)).as("숫자").isFalse();
        assertThat(PronunciationRules.flagged(word(0, "다", bad("ㅏ", "ㅓ", -3.0, true, 0)), 0)).as("문턱과 같으면 짚지 않는다").isFalse();
        assertThat(PronunciationRules.flagged(word(0, "다", bad("ㅏ", "ㅓ", -3.01, true, 0)), 0)).isTrue();
    }

    private static Phone ok(String jamo, boolean vowel, int syl) {
        return new Phone(jamo, jamo, 1.0, vowel, syl, 0, 100);
    }

    private static Phone bad(String expected, String heard, double lpr, boolean vowel, int syl) {
        return new Phone(expected, heard, lpr, vowel, syl, 200, 300);
    }

    private static Word word(int i, String w, Phone... phones) {
        return new Word(i, w, false, List.of(phones));
    }

    @Test
    void 받아쓴_글이_없거나_대본과_다르게_읽은_줄은_뺀다() {
        ScoredLine scored = new ScoredLine("다리가 아파", List.of(word(0, "다리가", bad("ㄹ", "ㄴ", -5, false, 1))));
        Report report = PronunciationRules.build(List.of(
                new LineInput(1, LINE, "다리가 아파", null, scored),
                new LineInput(2, LINE, "다리가 아파", "  ", scored),
                new LineInput(3, LINE, "다리가 아파", "오늘 날씨 좋네요 정말로", scored)));
        assertThat(report.empty()).isTrue();
        assertThat(report.skippedLines()).containsExactly(1, 2, 3);
        assertThat(report.skippedReasons()).containsExactly(
                new PronunciationRules.SkippedLine(1, PronunciationRules.SkipReason.NO_TRANSCRIPT),
                new PronunciationRules.SkippedLine(2, PronunciationRules.SkipReason.NO_TRANSCRIPT),
                new PronunciationRules.SkippedLine(3, PronunciationRules.SkipReason.OFF_SCRIPT));
    }

    @Test
    void 받아쓴_글이_상한보다_길면_견주지_않고_들은_소리로만_정한다() {
        List<Word> words = List.of(word(0, "다리가", ok("ㄷ", false, 0)));
        String atLimit = "다".repeat(PronunciationRules.TEXT_MAX);
        assertThat(PronunciationRules.use(new LineInput(1, LINE, atLimit, atLimit, new ScoredLine(atLimit, words))))
                .isEqualTo(PronunciationRules.Use.TRANSCRIPT);
        String over = atLimit + "다";
        assertThat(PronunciationRules.use(new LineInput(1, LINE, atLimit, over, new ScoredLine(atLimit, words))))
                .isEqualTo(PronunciationRules.Use.NO);
        assertThat(PronunciationRules.use(new LineInput(1, LINE, atLimit, over, new ScoredLine(atLimit, words, 0.9))))
                .isEqualTo(PronunciationRules.Use.AUDIO);
    }

    @Test
    void 채점하지_않은_줄은_받은_까닭을_그대로_남기고_까닭이_없으면_받아쓴_글로_정한다() {
        ScoredLine scored = new ScoredLine("다리", List.of(word(0, "다리", ok("ㄷ", false, 0))));
        Report report = PronunciationRules.build(List.of(
                new LineInput(1, LINE, "다리", "다리", scored),
                new LineInput(2, LINE, "머리", "머리", null, PronunciationRules.SkipReason.TOO_LONG),
                new LineInput(3, LINE, "허리", "허리", null),
                new LineInput(4, LINE, "소리", null, null)));
        assertThat(report.skippedLines()).containsExactly(2, 3, 4);
        assertThat(report.skippedReasons()).extracting(PronunciationRules.SkippedLine::reason).containsExactly(
                PronunciationRules.SkipReason.TOO_LONG, PronunciationRules.SkipReason.SCORING_FAILED,
                PronunciationRules.SkipReason.NO_TRANSCRIPT);
    }

    @Test
    void 한_어절에서는_가장_낮은_소리_하나만_세고_습관은_두_번_이상일_때만_낸다() {
        ScoredLine line = new ScoredLine("다리 머리", List.of(
                word(0, "다리", ok("ㄷ", false, 0), ok("ㅏ", true, 0), bad("ㄹ", "ㄴ", -4, false, 1), bad("ㅣ", "ㅔ", -6, true, 1)),
                word(1, "머리", ok("ㅁ", false, 0), ok("ㅓ", true, 0), bad("ㄹ", "ㄴ", -5, false, 1), ok("ㅣ", true, 1))));
        Report report = PronunciationRules.build(List.of(new LineInput(1, LINE, "다리 머리", "다리 머리", line)));
        assertThat(report.summary().sounds()).isEqualTo(8);
        assertThat(report.summary().clearSounds()).isEqualTo(5);
        assertThat(report.habit()).isNull(); // 모음 1(다리의 ㅣ, 더 낮다) + 첫소리 1 — 둘 다 한 번
        Report twice = PronunciationRules.build(List.of(
                new LineInput(1, LINE, "다리 머리", "다리 머리", line), new LineInput(2, LINE, "다리 머리", "다리 머리", line)));
        assertThat(twice.habit().habit()).isIn(Habit.VOWEL, Habit.ONSET);
        assertThat(twice.habit().count()).isEqualTo(2);
    }

    @Test
    void 줄마다_센_소리와_또렷한_소리를_따로_싣고_합은_전체와_같다() {
        ScoredLine first = new ScoredLine("다리 머리", List.of(
                word(0, "다리", ok("ㄷ", false, 0), ok("ㅏ", true, 0), bad("ㄹ", "ㄴ", -4, false, 1), bad("ㅣ", "ㅔ", -6, true, 1)),
                word(1, "머리", ok("ㅁ", false, 0), ok("ㅓ", true, 0), bad("ㄹ", "ㄴ", -5, false, 1), ok("ㅣ", true, 1))));
        ScoredLine second = new ScoredLine("소리", List.of(
                word(0, "소리", ok("ㅅ", false, 0), ok("ㅗ", true, 0), ok("ㄹ", false, 1), ok("ㅣ", true, 1))));
        Report report = PronunciationRules.build(List.of(
                new LineInput(1, LINE, "다리 머리", "다리 머리", first),
                new LineInput(2, LINE, "다리가 아파", null, first),
                new LineInput(3, LINE, "소리", "소리", second)));
        assertThat(report.lines()).extracting(l -> l.lineNo() + ":" + l.clearSounds() + "/" + l.sounds())
                .containsExactly("1:5/8", "3:4/4");
        assertThat(report.summary().sounds()).isEqualTo(12);
        assertThat(report.summary().clearSounds()).isEqualTo(9);
    }

    @Test
    void 줄마다_lpr_마이너스3_이하로_짚힌_어절을_낮은_순으로_두_개까지_칠한다() {
        ScoredLine line = new ScoredLine("다리 머리 허리 소리", List.of(
                word(0, "다리", ok("ㄷ", false, 0), bad("ㅏ", "ㅓ", -3.5, true, 0)),
                word(1, "머리", ok("ㅁ", false, 0), bad("ㅓ", "ㅗ", -8, true, 0)),
                word(2, "허리", ok("ㅎ", false, 0), bad("ㅓ", "ㅗ", -2.5, true, 0)),
                word(3, "소리", ok("ㅅ", false, 0), bad("ㅗ", "ㅜ", -4, true, 0))));
        Report report = PronunciationRules.build(List.of(
                new LineInput(7, LINE, "다리 머리 허리 소리", "다리 머리 허리 소리", line),
                new LineInput(8, LINE, "다리가 아파", null, line)));
        assertThat(report.lines()).hasSize(1);
        assertThat(report.lines().get(0).lineNo()).isEqualTo(7);
        assertThat(report.lines().get(0).lineId()).isEqualTo(LINE);
        assertThat(report.lines().get(0).text()).isEqualTo("다리 머리 허리 소리");
        // -2.5(허리)는 문턱 밖, -3.5(다리)는 셋째로 낮아 빠진다. 남은 둘은 줄 안 순서로.
        assertThat(report.lines().get(0).marks()).extracting(PronunciationRules.Mark::word).containsExactly("머리", "소리");
    }

    @Test
    void 감탄사_숫자_어절_고요의_구요는_짚지_않는다() {
        Word number = new Word(1, "육십개", true, List.of(bad("ㄱ", "ㄴ", -7, false, 2)));
        ScoredLine line = new ScoredLine("아 육십개 있고요", List.of(
                word(0, "아", bad("ㅏ", "ㅔ", -5, true, 0)), number,
                word(2, "있고요", ok("ㅣ", true, 0), bad("ㅗ", "ㅜ", -4, true, 1))));
        Report report = PronunciationRules.build(List.of(new LineInput(1, LINE, "아 60개 있고요", "아 육십 개 있구요", line)));
        assertThat(report.summary().sounds()).isEqualTo(2);
        assertThat(report.summary().clearSounds()).isEqualTo(2);
        assertThat(report.habit()).isNull();
    }

    @Test
    void 대본대로_읽은_줄에서_다른_말로_받아쓴_어절을_고른다() {
        ScoredLine line = new ScoredLine("육백억이요 전액 캐쉬", List.of(
                word(0, "육백억이요", ok("ㅠ", true, 0)), word(1, "전액", ok("ㅈ", false, 0)), word(2, "캐쉬", ok("ㅋ", false, 0))));
        Report report = PronunciationRules.build(List.of(new LineInput(11, LINE, "육백억이요. 전액 캐쉬.", "육백억이요 전에 캐쉬", line)));
        assertThat(report.misheard()).singleElement().satisfies(m -> {
            assertThat(m.word()).isEqualTo("전액");
            assertThat(m.heard()).isEqualTo("전에");
            assertThat(m.lineNo()).isEqualTo(11);
        });
    }

    @Test
    void 자모_유사도() {
        assertThat(PronunciationRules.similarity("전액", "전액")).isEqualTo(1.0);
        assertThat(PronunciationRules.similarity("전액", "전에")).isBetween(0.5, 0.8);
        assertThat(PronunciationRules.similarity("", "")).isEqualTo(1.0);
    }

    @Test
    void 받아쓰기의_숫자는_한글로_읽어_대본과_맞춘다() {
        ScoredLine line = new ScoredLine("나 벌써 스물아홉이야", List.of(
                word(0, "나", ok("ㄴ", false, 0)), word(1, "벌써", ok("ㅂ", false, 0)), word(2, "스물아홉이야", ok("ㅅ", false, 0))));
        Report report = PronunciationRules.build(List.of(new LineInput(6, LINE, "나 벌써 스물아홉이야.", "나 벌써 29이야", line)));
        assertThat(report.skippedLines()).isEmpty();
        assertThat(report.summary().linesUsed()).isEqualTo(1);
        assertThat(report.misheard()).as("숫자로 받아쓴 것은 다르게 알아들은 말이 아니다").isEmpty();
    }

    @Test
    void 받아쓰기가_잘렸어도_들은_소리가_대본과_같으면_쓰되_다르게_알아들은_말은_내지_않는다() {
        List<Word> words = List.of(word(0, "오디션", bad("ㅗ", "ㅓ", -5, true, 0)), word(1, "떨어진", ok("ㄸ", false, 0)),
                word(2, "거", ok("ㄱ", false, 0)));
        Report heard = PronunciationRules.build(List.of(new LineInput(4, LINE, "오디션 떨어진 거", "김", new ScoredLine("오디션 떨어진 거", words, 0.86))));
        assertThat(heard.skippedLines()).isEmpty();
        assertThat(heard.summary().linesUsed()).isEqualTo(1);
        // 받아쓰기('김')로 고른 말은 없고, 칠한 어절의 들린 소리만 남는다.
        assertThat(heard.misheard()).singleElement().satisfies(m -> {
            assertThat(m.word()).isEqualTo("오디션");
            assertThat(m.heard()).startsWith("'어'처럼 들렸어요");
        });

        Report half = PronunciationRules.build(List.of(new LineInput(4, LINE, "오디션 떨어진 거", "김", new ScoredLine("오디션 떨어진 거", words, 0.42))));
        assertThat(half.skippedLines()).containsExactly(4);
        Report old = PronunciationRules.build(List.of(new LineInput(4, LINE, "오디션 떨어진 거", "김", new ScoredLine("오디션 떨어진 거", words))));
        assertThat(old.skippedLines()).containsExactly(4);
    }

    @Test
    void 숫자_읽기() {
        assertThat(KoreanNumbers.readings("나 29이야")).containsExactly("나 29이야", "나 이십구이야", "나 스물아홉이야");
        assertThat(KoreanNumbers.sino(6_000_000)).isEqualTo("육백만");
        assertThat(KoreanNumbers.sino(10_000)).isEqualTo("만");
        assertThat(KoreanNumbers.sino(1_150)).isEqualTo("천백오십");
        assertThat(KoreanNumbers.readings("숫자 없음")).containsExactly("숫자 없음");
    }

    @Test
    void 습관은_같은_소리가_같은_소리로_확실히_바뀐_것이_두_번_이상일_때만_낸다() {
        ScoredLine mixed = new ScoredLine("너 머리", List.of(
                word(0, "너", ok("ㄴ", false, 0), bad("ㅓ", "ㅗ", -7, true, 0)),
                word(1, "머리", ok("ㅁ", false, 0), bad("ㅓ", "ㅏ", -7, true, 0), ok("ㄹ", false, 1), ok("ㅣ", true, 1))));
        assertThat(PronunciationRules.build(List.of(new LineInput(1, LINE, "너 머리", "너 머리", mixed))).habit())
                .as("모음이 두 번 짚혔어도 바뀐 소리가 다르면 습관이 아니다").isNull();

        ScoredLine weak = new ScoredLine("너 거기", List.of(
                word(0, "너", ok("ㄴ", false, 0), bad("ㅓ", "ㅗ", -4, true, 0)),
                word(1, "거기", ok("ㄱ", false, 0), bad("ㅓ", "ㅗ", -4.5, true, 0))));
        assertThat(PronunciationRules.build(List.of(new LineInput(1, LINE, "너 거기", "너 거기", weak))).habit())
                .as("lpr -5 보다 덜 확실하면 세지 않는다").isNull();

        ScoredLine sure = new ScoredLine("너 거기", List.of(
                word(0, "너", ok("ㄴ", false, 0), bad("ㅓ", "ㅗ", -6, true, 0)),
                word(1, "거기", ok("ㄱ", false, 0), bad("ㅓ", "ㅗ", -5.5, true, 0))));
        HabitItem habit = PronunciationRules.build(List.of(new LineInput(1, LINE, "너 거기", "너 거기", sure))).habit();
        assertThat(habit.habit()).isEqualTo(Habit.VOWEL);
        assertThat(habit.count()).isEqualTo(2);
        assertThat(habit.examples()).extracting(e -> e.expected() + e.heard()).containsOnly("ㅓㅗ");
    }

    @Test
    void 칠한_어절마다_그_소리를_들린_소리로_바꿔_읽은_말을_붙인다() {
        // 안녕 = [ㅏ ㄴ][ㄴ ㅕ ㅇ] — 둘째 음절 첫소리 ㄴ이 ㅁ으로 들렸다(11/1 운영 녹음과 같은 결과).
        Word annyeong = word(0, "안녕", ok("ㅏ", true, 0), ok("ㄴ", false, 0),
                bad("ㄴ", "ㅁ", -5.1, false, 1), ok("ㅕ", true, 1), ok("ㅇ", false, 1));
        // 앉아는 소리대로 [ㅏ ㄴ][ㅈ ㅏ] — ㅈ이 ㅊ으로 들렸다.
        Word anja = word(1, "앉아", ok("ㅏ", true, 0), ok("ㄴ", false, 0), bad("ㅈ", "ㅊ", -4, false, 1), ok("ㅏ", true, 1));
        // 받침이 다르게 들린 것: 밥 [ㅂ ㅏ ㅂ] 의 받침 ㅂ → ㄱ
        Word bap = word(2, "밥", ok("ㅂ", false, 0), ok("ㅏ", true, 0), bad("ㅂ", "ㄱ", -6, false, 0));
        Report report = PronunciationRules.build(List.of(
                new LineInput(8, LINE, "안녕.", "안녕", new ScoredLine("안녕", List.of(annyeong))),
                new LineInput(3, LINE, "앉아 밥", "앉아 밥", new ScoredLine("앉아 밥", List.of(anja, bap)))));
        assertThat(report.misheard()).extracting(m -> m.lineNo() + ":" + m.word() + "→" + m.heard().split("처럼")[0])
                .containsExactly("3:앉아→'안차'", "3:밥→'박'", "8:안녕→'안명'");
        assertThat(report.misheard().get(2).heard()).isEqualTo("'안명'처럼 들렸어요. '녕'의 첫소리 ㄴ이 ㅁ에 가까웠어요(자음이 바뀜). "
                + "둘 다 콧소리예요. ㄴ은 혀끝을 윗잇몸에 대고, ㅁ은 두 입술을 닫아요. 입술은 뗀 채 혀끝을 윗잇몸에 대고 '녀-녀-녕', 그다음 '안녕'.");
        assertThat(report.lines()).filteredOn(l -> l.lineNo() == 8).singleElement()
                .satisfies(l -> assertThat(l.marks().get(0).detail().where()).isEqualTo("'녕'의 첫소리 ㄴ이 ㅁ에 가까웠어요"));
        for (Misheard m : report.misheard()) {
            System.out.println("PREVIEW " + m.word() + " → " + m.heard());
        }
    }

    @Test
    void 음절_자리가_없거나_그_자리에_올_수_없는_소리면_들린_말을_만들지_않는다() {
        Word noSyllable = new Word(0, "다리", false, List.of(new Phone("ㄹ", "ㄴ", -5, false, null, 0, 100)));
        assertThat(PronunciationRules.heard(noSyllable, noSyllable.phones().get(0))).isNull();
        Phone toTense = bad("ㅂ", "ㄸ", -5, false, 0);
        Word coda = word(0, "밥", ok("ㅂ", false, 0), ok("ㅏ", true, 0), toTense);
        assertThat(PronunciationRules.heard(coda, toTense)).as("ㄸ은 받침에 올 수 없다").isNull();
    }

    @Test
    void 받아쓰기로_고른_말은_같은_어절의_들린_소리가_있으면_빼고_세_개까지만_더한다() {
        // 전액은 소리대로 [ㅈ ㅓ][ㄴ ㅐ ㄱ] — 받침 ㄱ이 ㄷ으로 들렸다.
        Word jeonaek = word(1, "전액", ok("ㅈ", false, 0), ok("ㅓ", true, 0), ok("ㄴ", false, 1),
                ok("ㅐ", true, 1), bad("ㄱ", "ㄷ", -4, false, 1));
        ScoredLine line = new ScoredLine("육백억이요 전액 캐쉬", List.of(word(0, "육백억이요", ok("ㅠ", true, 0)), jeonaek,
                word(2, "캐쉬", ok("ㅋ", false, 0))));
        Report report = PronunciationRules.build(List.of(new LineInput(11, LINE, "육백억이요. 전액 캐쉬.", "육백억이요 전에 캐쉬", line)));
        assertThat(report.misheard()).singleElement().satisfies(m -> {
            assertThat(m.word()).isEqualTo("전액");
            assertThat(m.heard()).startsWith("'저낻'처럼 들렸어요");
        });
    }
}
