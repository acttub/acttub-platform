package com.acttub.actingapi.reading.reading.domain.script;

import static com.acttub.actingapi.reading.reading.domain.script.StoppableText.matcher;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 원문 줄마다의 판정({@link Row})과, 조립({@link SplitDraft}) 전에 그 화자를 다듬는 규칙 (reading.script 「나누기 작업」). 판정은
 * {@link RuleSplit} 이 낸다.
 */
public final class SplitRows {
    // 줄마다 여러 번 부르는 자리라 String.matches·split·replaceAll 처럼 부를 때마다 컴파일하지 않는다.
    private static final Pattern TRAILING_MARKS = Pattern.compile("[\\s:：.,，、\\-—]+$");


    /** 이보다 긴 글은 이름이 아니다. 뒤따르는 이름 정규식은 긴 글에서 제곱으로 느려지는데 줄 하나는 원문만큼 길 수 있다. */
    private static final int NAME_TEXT_MAX = 200;
    /** 함께 말하는 화자의 이름 구분. */
    private static final Pattern SPEAKERS = Pattern.compile("[,，/·&+、]");
    /** 줄 맨 앞 이름 + 쌍점 머리. */
    private static final Pattern COLON_HEAD = Pattern.compile("([^:：]{1,10}?)\\s*[:：][\\s\\p{Z}]*(?=\\S)");
    /** 여러 낱말에 문장 끝 부호로 끝나는 글 — 이름이 아니라 말이다. */
    private static final Pattern SENTENCE = Pattern.compile("\\S+\\s.*[.?!…。]");
    /** 블록 형식의 이름 줄로 볼 짧은 이름(글자·숫자·공백 10자까지). */
    private static final Pattern NAME_LINE = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} ]{0,9}");
    /** 효과음 화자 표기(띄어쓰기·괄호 무시) — 「(음 향)」은 배역이 아니라 지문이다(SOMA-709). */
    private static final Pattern SOUND = Pattern.compile("(?iu)음향|효과음?|배경음악?|음악|sfx|se|bgm|sound");
    /** 괄호 화자 중 화면 밖 목소리 — 「(목소리) 거기 누구야?」는 들리는 말이라 대사다. */
    private static final Pattern VOICE = Pattern.compile("(?iu)목?소리|음성|전화|v\\.?o\\.?|o\\.?s\\.?|off");

    private SplitRows() {
    }

    static String nameOf(String header) {
        // 원문 줄도 그대로 들어온다 — 이만큼 긴 글은 이름이 아니다
        if (header.length() > NAME_TEXT_MAX) {
            return "";
        }
        String name = matcher(TRAILING_MARKS, ScriptText.visible(header).strip()).replaceAll("");
        if (name.length() > 1 && (name.startsWith("[") && name.endsWith("]") || name.startsWith("(") && name.endsWith(")"))) {
            name = name.substring(1, name.length() - 1).strip();
        }
        return name.codePoints().anyMatch(Character::isLetter) ? name : "";
    }

    /**
     * 배역이 빈 대사를 채운다 (SOMA-663). 줄이 이 대본의 배역 이름 + 공백·구분 부호로 시작하면 그 배역, 아니면 바로 앞 대사의
     * 배역이다(그 사이에는 무시 줄만 있어야 한다 — 블록 형식의 이름 줄). 채우지 못한 줄은 판정에서 뺀다 — 조립이 지문으로 둔다.
     */
    public static void fillSpeakers(List<NumberedLine> lines, Map<Integer, Row> rows) {
        sentences(lines, rows);
        List<String> known = rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE && !row.speaker().isEmpty())
                .map(Row::speaker).distinct().sorted(Comparator.comparingInt(String::length).reversed()).toList();
        String previous = null;
        for (NumberedLine line : lines) {
            Row row = rows.get(line.no());
            if (row == null || row.kind() != Kind.DIALOGUE && row.kind() != Kind.IGNORE) {
                previous = null;
                continue;
            }
            if (row.kind() == Kind.IGNORE) {
                // 블록 형식의 이름 줄(「앰버, 페니, 트레이시」)이면 그 뒤 대사는 그 배역이다.
                String name = nameOf(line.text());
                previous = known.contains(name) ? name : previous;
                continue;
            }
            if (row.speaker().isEmpty()) {
                String speaker = leadingName(line.text(), known);
                speaker = speaker != null ? speaker : previous;
                if (speaker == null) {
                    rows.remove(line.no());
                    continue;
                }
                row = new Row(row.no(), Kind.DIALOGUE, speaker, row.header());
                rows.put(row.no(), row);
            }
            previous = row.speaker();
        }
    }

    /**
     * 줄 전체가 배역 칸에 든 대사 — 여러 낱말이고 문장 끝 부호로 끝나면 이름이 아니라 말이다 (SOMA-663 M8 부분 D). 이름으로 받으면 뒤
     * 줄들이 그 문장을 화자로 이어받았다(재생 054 「누가 대신 써넣었는지도 모르고요.」). 줄이 다른 줄이 쓰는 배역 이름 + 공백으로 시작하면 그
     * 배역과 머리로(「리틀이네즈 유명세 있는 사람은 전부 저래요?」, 재생 007), 짧은 이름 + 쌍점으로 시작하면 그 이름과 머리로(「다같이 : 온새미로
     * 파이팅!」, 재생 029), 아니면 배역을 비워 앞 대사에 잇는다.
     */
    static void sentences(List<NumberedLine> lines, Map<Integer, Row> rows) {
        List<String> known = rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE && !row.speaker().isEmpty()
                && !matcher(SENTENCE, row.speaker()).matches()).map(Row::speaker).distinct()
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        for (NumberedLine line : lines) {
            Row row = rows.get(line.no());
            String text = ScriptText.visible(line.text()).stripLeading();
            if (row == null || row.kind() != Kind.DIALOGUE || !matcher(SENTENCE, row.speaker().strip()).matches()
                    || !CharacterNames.squash(text).equals(CharacterNames.squash(row.speaker()))) {
                continue;
            }
            int body = known.stream().mapToInt(listed -> bodyAfter(text, listed)).filter(at -> at > 0).findFirst().orElse(0);
            Matcher colon = matcher(COLON_HEAD, text);
            if (body > 0) {
                String head = text.substring(0, body);
                rows.put(line.no(), new Row(line.no(), Kind.DIALOGUE, head.strip(), head));
            } else if (colon.lookingAt() && matcher(NAME_LINE, colon.group(1).strip()).matches()) {
                rows.put(line.no(), new Row(line.no(), Kind.DIALOGUE, colon.group(1).strip(), colon.group()));
            } else {
                rows.put(line.no(), new Row(line.no(), Kind.DIALOGUE, "", ""));
            }
        }
    }

    /** 글이 {@code name} 과 공백류로 시작하면 그 뒤 말이 시작하는 자리, 아니면 -1. 줄 끝까지 공백류뿐이면 마지막 특수 공백을 말로 본다. */
    static int bodyAfter(String text, String name) {
        if (!text.startsWith(name)) {
            return -1;
        }
        int at = name.length();
        while (at < text.length() && gap(text.charAt(at))) {
            at++;
        }
        if (at == text.length()) {
            do {
                at--;
            } while (at > name.length() && CharacterNames.blank(text.charAt(at)));
        }
        return at > name.length() ? at : -1;
    }

    /** 공백류({@code [\s\p{Z}]})인가. */
    static boolean gap(char c) {
        return CharacterNames.blank(c) || Character.isSpaceChar(c);
    }

    /**
     * 원문 어디에도(띄어쓰기 무시) 없는 대사 화자 이름을 원문 근거가 있는 이름으로 바꾼다 (SOMA-663 M3). 근거는 그 줄 머리의 이름, 그 줄을 시작하는 다른 대사의 원문 화자 이름, 바로 위 블록 형식의 이름 줄
     * 순이고, 근거가 없는 줄(이어지는 줄)은 같은 이름의 다른 줄에서 가장 많이 나온 근거를 따른다. 근거가 하나도 없는 이름은 그대로 둔다 —
     * 조립이 원문 머리로 바로잡는다. 여럿이 함께 하는 화자(「JIMMY/SAND」)는 이름마다 본다. 이름 없는 독백(「화자」)에는 쓰지 않는다.
     */
    public static void ground(List<NumberedLine> lines, Map<Integer, Row> rows) {
        String source = CharacterNames.squash(ScriptText.visible(String.join("\n", lines.stream().map(NumberedLine::text).toList())));
        Map<String, Boolean> grounded = new HashMap<>();
        rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE)
                .forEach(row -> grounded.computeIfAbsent(row.speaker(), speaker -> grounded(speaker, source)));
        List<String> known = rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE && !row.speaker().isBlank()
                && grounded.get(row.speaker())).map(Row::speaker).distinct()
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        Map<Integer, String> found = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> votes = new LinkedHashMap<>();
        NumberedLine above = null;
        for (NumberedLine line : lines) {
            Row row = rows.get(line.no());
            if (row != null && row.kind() == Kind.DIALOGUE && !grounded.get(row.speaker())) {
                String text = CharacterNames.squash(ScriptText.visible(line.text()));
                Row before = above == null ? null : rows.get(above.no());
                String name = before != null && before.kind() == Kind.IGNORE ? nameOf(above.text()) : "";
                String header = nameOf(row.header());
                String speaker = matcher(NAME_LINE, header).matches() ? header : known.stream()
                        .filter(listed -> CharacterNames.squash(listed).length() >= 2 && text.startsWith(CharacterNames.squash(listed)))
                        .findFirst().orElse(matcher(NAME_LINE, name).matches() ? name : null);
                if (speaker != null) {
                    found.put(line.no(), speaker);
                    votes.computeIfAbsent(row.speaker(), key -> new LinkedHashMap<>()).merge(speaker, 1, Integer::sum);
                }
            }
            above = line;
        }
        rows.replaceAll((no, row) -> {
            if (row.kind() != Kind.DIALOGUE || grounded.get(row.speaker())) {
                return row;
            }
            String speaker = found.getOrDefault(no, votes.getOrDefault(row.speaker(), Map.of()).entrySet().stream()
                    .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(row.speaker()));
            return new Row(no, Kind.DIALOGUE, speaker, row.header());
        });
    }

    /**
     * 효과음 표기(「(음 향)」·「효과음」)나 괄호로만 된 화자(「(천둥)」)의 대사 판정을 지문으로 바꾼다 (SOMA-709). 머리도 버려 줄 글이 그대로 지문이
     * 된다. 괄호 안이 다른 줄이 쓰는 배역 이름이거나 내레이션·화면 밖 목소리 표시면 둔다.
     */
    public static void sounds(Map<Integer, Row> rows) {
        Set<String> known = rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE).map(row -> CharacterNames.squash(row.speaker()))
                .collect(Collectors.toSet());
        rows.replaceAll((no, row) -> {
            String name = CharacterNames.squash(row.speaker());
            boolean wrapped = name.length() > 2 && name.startsWith("(") && name.endsWith(")");
            String inner = wrapped ? name.substring(1, name.length() - 1) : name;
            boolean sound = matcher(SOUND, inner).matches()
                    || wrapped && !known.contains(inner) && !CharacterNames.narration(inner) && !CharacterNames.narration(name)
                    && !matcher(VOICE, inner).matches();
            return row.kind() == Kind.DIALOGUE && sound ? new Row(no, Kind.DIRECTION, "", "") : row;
        });
    }

    private static boolean grounded(String speaker, String source) {
        return List.of(SPEAKERS.split(speaker)).stream().map(CharacterNames::squash).allMatch(source::contains);
    }

    /**
     * 줄이 {@code 이름:}·{@code [이름]}·{@code 이름⇥} 처럼 아는 배역 이름 + 구분 부호·탭·U+3000·공백 두 칸으로 시작하면 그 이름. 공백 한
     * 칸은 보지 않는다 — 앞 대사가 이어지는 줄이 「트레이시 턴블라드가 소개하는 춤 입니다」처럼 이름으로 시작할 수 있다.
     */
    private static String leadingName(String text, List<String> known) {
        String line = ScriptText.visible(text).stripLeading();
        int start = line.startsWith("[") || line.startsWith("(") ? 1 : 0;
        for (String name : known) {
            int end = start + name.length();
            if (!line.startsWith(name, start) || end >= line.length()) {
                continue;
            }
            if ("\t\u3000:：.)]".indexOf(line.charAt(end)) >= 0 || line.startsWith("  ", end)) {
                return name;
            }
        }
        return null;
    }

    /**
     * 줄 하나의 판정.
     *
     * @param header 그 줄 맨 앞에서 뗄 부분(예: {@code 윤서: }). 없으면 빈 문자열
     */
    public record Row(int no, Kind kind, String speaker, String header) {
    }

    /** 대사·지문·장면 머리·제목·등장인물 소개·무시(쪽 번호, 이름만 있는 줄). */
    public enum Kind {
        DIALOGUE, DIRECTION, SCENE, TITLE, CAST, IGNORE
    }
}
