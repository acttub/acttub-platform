package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.reading.reading.StoppableText.matcher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.reading.reading.SplitRows.Kind;
import com.acttub.actingapi.reading.reading.SplitRows.Row;

/**
 * 규칙 나누기 (SOMA-1090). 줄마다 종류·배역·떼어낼 머리({@link SplitRows.Row})를 원문 모양만 보고 낸다. {@link #of} 가 확신하는 줄만
 * 답하고, {@link #full} 이 비운 줄을 채운다.
 *
 * <p>규칙: 쪽 번호·반복 머리글·블록 형식의 이름 줄은 무시,
 * 괄호로만 된 줄은 지문, 대사 안의 짧은 괄호 지문은 대사에 둔다. 배역은 등장인물 소개·쌍점 머리·대괄호 머리·대문자 이름+마침표·
 * 블록 이름 줄에서 모으고, 「이름 + 띄어쓰기」 머리는 그렇게 모은 이름이거나 다른 모양이 주된 대본이 아닐 때 자주 줄 앞에 나오는
 * 이름만 받는다. 머리는 조립({@link SplitDraft})이 화자 이름으로 원문에서 다시 찾으므로 여기 머리는 참고값이다.
 *
 * <p>빈 줄: 원문의 빈 줄과, 보이지 않는 글자(폭 없는 공백·한글 채움 문자·줄바꿈 없는 공백)만 있는 줄. 블록은 빈 줄에서 끝난다.
 *
 * <p>{@link #of} 는 판단을 못 하는 줄(머리 없는 줄이 대사 바로 뒤에 붙어 있음 등)에 답하지 않는다. 2026-11-19 운영 대본 1,784편 재생에서 반복 쪽
 * 머리글이 블록 이름으로, 한글 채움 문자 줄이 글 있는 줄로 읽혀 블록형 일치가 23%였다 — 그 두 자리를 막았다.
 */
final class RuleSplit {
    // 줄마다 여러 번 부르는 자리라 String.matches·split·replaceAll 처럼 부를 때마다 컴파일하지 않는다.
    private static final Pattern HANGUL_WORD = Pattern.compile("\\p{IsHangul}+");
    private static final Pattern SHORT_NUMBER = Pattern.compile("\\d{1,2}");
    private static final Pattern CAST_NAME_END = Pattern.compile("[\\s,，:：(（]");
    private static final Pattern LEADING_DASHES = Pattern.compile("^[\\s\\-–—_]++");
    private static final Pattern GIVEN_NAME = Pattern.compile("\\p{IsHangul}{2,3}");
    private static final Pattern LATIN_NAME = Pattern.compile("[A-Za-z][A-Za-z.'\\-]{1,11}+");
    private static final Pattern INLINE_NAMES = Pattern.compile("[,，、/·]");
    private static final Pattern SPACE_RUN = Pattern.compile("\\s+");
    private static final Pattern NAME_SUFFIX = Pattern.compile("[0-9A-Za-z]{1,3}|[갑을병정무]");
    private static final Pattern JUROR_NUMBER = Pattern.compile("\\d{1,3}번");
    private static final Pattern CAPS_NAME = Pattern.compile("[A-Z][A-Z'.\\-]{1,15}");
    private static final Pattern HANGUL_UP_TO_7 = Pattern.compile("\\p{IsHangul}{1,7}");
    private static final Pattern HANGUL_UP_TO_5 = Pattern.compile("\\p{IsHangul}{1,5}");


    /** 대본의 주된 머리 모양. 보고·평가용이다. */
    public enum Format { COLON, BRACKET, PERIOD, BLOCK, SPACE, MIXED, NONE }

    /**
     * @param rows 답한 줄. 번호 → 판정
     * @param roster 모은 배역 이름(처음 나온 순서) 중 대사가 있는 것
     * @param format 주된 머리 모양
     */
    public record Result(Map<Integer, Row> rows, List<String> roster, Format format) {
        /** 대사 줄 수. */
        public long dialogues() {
            return rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE).count();
        }
    }

    /** 「이름 + 띄어쓰기」 머리를 소개 없이 받으려면 이만큼 이상 줄 앞에 나와야 한다. */
    static final int SPACE_HEAD_MIN = 3;
    /** 배역 이름 길이 상한(글자). 「남자 1」「LOMOV」「어머니」 정도를 넘는 머리는 이름이 아니라 말이다. */
    static final int NAME_MAX = 12;

    /**
     * 보이지 않거나 공백 노릇만 하는 글자 — 폭 없는 공백, BOM, 단어 결합자, 한글 채움 문자(ㅤ·ﾠ·초성·중성 채움), 쓰기 방향 표시(PDF 에서 줄마다
     * 붙어 나오는 U+202D·U+202C 등), 줄바꿈 없는 공백들. 방향 표시가 이름 앞뒤에 붙어 「이름 + 띄어쓰기」 머리를 못 찾던 자리다.
     */
    private static final Pattern INVISIBLE = Pattern.compile("[\\u0000\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF\\u2060\\u3164\\uFFA0\\u115F\\u1160]");
    /** 줄바꿈 없는 공백들 — 지우지 않고 보통 공백으로 바꾼다. 지우면 「에이코␣뭐고」가 「에이코뭐고」로 붙는다(2026-11-21 희곡 재생). */
    private static final Pattern WIDE_SPACE = Pattern.compile("[\\u00A0\\u2007\\u202F]");
    private static final Pattern PAGE = Pattern.compile("(?iu)[-–—(\\[]?\\s*+(?:p\\.?|page|쪽)?\\s*+\\d{1,3}\\s*+(?:쪽|/\\s*+\\d{1,3})?\\s*+[-–—)\\]]?");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern SCENE = Pattern.compile(
            "(?iu)(?:s\\s*#\\s*\\d+|#\\s*\\d+|씬\\s*\\d+|scene\\s+[0-9ivx]+|act\\s+[0-9ivx]+|int\\.|ext\\.|"
                    + "제\\s*[0-9일이삼사오육칠팔구십]+\\s*(?:막|장|경|장면)|[0-9]+\\s*(?:막|장)(?=\\s|$|[.:])|프롤로그|에필로그|막간)(?:\\b|\\s|[.:/,]|$).*");
    /** 괄호 한 묶음이 줄 전체인 줄 — 「(웃으며)」「[무대 어두워진다]」. 「[민수] 가자! (웃으며)」처럼 대괄호로 시작해 괄호로 끝나는 대사 줄은 아니다. */
    private static final Pattern PAREN_ONLY = Pattern.compile("\\([^()]*\\)|（[^（）]*）|\\[[^\\[\\]]*]|［[^［］]*］");
    /** 이름 줄 괄호 속 목소리 표시 — 「민수 (V.O.)」는 이름 줄이고, 「민수 (창밖을 본다)」는 그 사람의 행동 지문이다. */
    private static final Pattern VOICE_MARK = Pattern.compile(
            "(?iu)\\s*(?:v\\.?\\s*o\\.?|o\\.?\\s*s\\.?|o\\.?\\s*c\\.?|e|f|off|cont'?d|소리|목소리|전화|전화\\s*목소리|내레이션|나레이션|독백|방백|노래|이어서|계속|속마음|생각|화면|영상|녹음|음성)\\s*");
    /** 장면 표기 더 — 「12. 거실, 밤」「- 암전 -」「장면 2」「S# 골목 - 밤」. */
    private static final Pattern SCENE_MORE = Pattern.compile(
            "(?iu)\\d{1,3}\\.\\s*[^.!?]{1,20}?[,/\\-–].*|[-–—=~*]\\s*[가-힣A-Za-z]{1,4}\\s*[-–—=~*]|"
                    + "(?:장면|막|장|씬|신|에피소드|챕터|파트|part|chapter|episode)\\s*\\d{1,3}\\s*[.:]?|s\\s*#.*|"
                    // 「에피소드 1 — 첫 만남」처럼 회차 번호 뒤에 짧은 제목이 붙은 줄(2026-11-24 운영 대본에서 「에피소드」가 배역이 됐다)
                    + "(?:에피소드|챕터|파트|episode|chapter|part)[^\\S\\n]*+\\d{1,3}[^\\S\\n]*+[—–\\-:][^\\n]{0,40}");
    /** 작가·연출 표기 줄. 「작」「글」은 쌍점이 있을 때만(「글쎄, …」는 대사다). */
    private static final Pattern AUTHOR = Pattern.compile(
            "(?iu)(?:(?:작|글)\\s*+[:：]|(?:극본|각본|각색|원작|연출|작가|지은이)\\s*+[:：]?+|written by\\b|by(?=\\s))\\s*+\\S.*");
    /** 만든 사람 표기 — 「지도교사 : …」「무대감독: …」. 대사 앞이면 제목 묶음이다. */
    private static final Pattern CREDIT = Pattern.compile(
            "(?iu)(?:지도\\s*(?:교사|선생님?)|학생\\s*연출|조연출|연출|무대\\s*감독|기획(?:\\s*팀장)?|제작|프로듀서|pd|촬영|편집|안무|"
                    + "음악\\s*감독|음향|조명|의상|분장|소품|무대|무대\\s*디자인|드라마투르그|각색|극본|작가|원작|번역|출연|조감독|조명보|"
                    + "의상\\s*분장|영상|그래픽|홍보|사진|무대\\s*미술|기술\\s*감독|제작\\s*감독|하우스\\s*매니저|오퍼레이터)"
                    + "(?:\\s*(?:감독|팀장|담당|팀|디자이너|디자인|크루|보))?");
    private static final Pattern CAST_HEADER = Pattern.compile(
            "(?iu)(?:등장\\s*+인물|나오는\\s*+(?:사람들?|이들?|인물들?)|등장인물\\s*+소개|배역|인물|cast|characters)\\s*+(?:[:：]\\s*+(.*))?");
    /** 소개 줄: 「윤기 --- 서른둘」「민재: 스물일곱, …」「세라(29) …」「아이, 일곱 살」. */
    private static final Pattern CAST_LINE = Pattern.compile("([^\\s:：,(（\\-–—]{1,12}(?: [0-9A-Za-z]{1,3})?)(?:\\s*+(?:[-–—]{1,3}|[:：]|[,(（])|\\s{2,}+)\\s*+\\S.*");
    private static final Pattern COLON_HEAD = Pattern.compile("([^\\s:：()（）\\[\\]][^:：]{0,13}?)\\s*[:：]\\s*(?=\\S)");
    private static final Pattern BRACKET_HEAD = Pattern.compile("\\[\\s*+([^\\]]{1,12}?)\\s*+]\\s*+(?=\\S)");
    private static final Pattern PERIOD_HEAD = Pattern.compile("([A-Z][A-Z'\\- ]{0,18}[A-Z])\\.\\s+(?=\\S)");
    /** 한글 이름 + 마침표 머리 — 「민수. 어디 가?」「민수. (웃으며) 가자」. 번역 희곡 모양이다. 흔한 말(「그래. 가자」)과 갈라야 해서 주된 모양일 때만 쓴다. */
    private static final Pattern HANGUL_PERIOD_HEAD = Pattern.compile("(\\p{IsHangul}{1,7}+)\\.[^\\S\\n]++(?=\\S)");
    private static final Pattern SPACE_HEAD = Pattern.compile("(\\S{1,8})(\\s+)(?=\\S)");
    /** 글자 사이를 띄운 이름 머리: 「베 티 …」「헤 일 …」(양쪽 맞춤 PDF). 한 글자씩 띄운 2~4글자. */
    private static final Pattern SPACED_HEAD = Pattern.compile("(\\p{IsHangul}(?: \\p{IsHangul}){1,3})\\s+(?=\\S)");
    /**
     * 탭으로 나눈 머리: 「택배⇥…」「7번 배심원⇥…」「경비 ⇥⇥…」「7번 배심원(웃으며)⇥…」. 이름은 앞뒤가 공백이 아닌 12자까지이고 이름 뒤 괄호
     * 지시는 이름에 넣지 않는다. 표에서 옮긴 대본이 이 모양이다.
     */
    private static final Pattern TAB_HEAD = Pattern.compile(
            "([^\\t\\s(（:：]++(?:[^\\S\\t]++[^\\t\\s(（:：]++){0,2})[^\\S\\t]*+(?:[(（][^)）\\t]{0,30}+[)）])?+[^\\S\\t]*+[:：]?[^\\S\\t]*+\\t\\s*+(?=\\S)");
    /** 「무대 …」「무대, …」「[무대] …」 — 무대를 화자 자리에 적은 지문. */
    private static final Pattern STAGE = Pattern.compile("(?:무대(?:[^\\S\\n]*+[,，:：])?|[\\[［]무대[\\]］])[^\\S\\n]*+(?<=[\\s\\]］])\\S.*");
    /** 두 낱말 이름의 둘째 낱말로 받는 호칭·역할 — 「김 형사」「늙은 여자」「아파트 경비」. */
    private static final Set<String> TITLE_WORDS = Set.of("형사", "선생", "선생님", "부인", "씨", "양", "군", "과장", "부장", "대리", "사장",
            "회장", "박사", "교수", "기자", "경관", "경비", "간호사", "엄마", "아빠", "모", "부", "할머니", "할아버지", "아저씨", "아줌마", "언니",
            "오빠", "누나", "형", "동생", "배심원", "주임", "반장", "경위", "경사", "순경", "의사", "실장", "팀장", "국장", "원장", "소장", "차장",
            "대표", "감독", "작가", "목소리", "소리", "여자", "남자", "노인", "소녀", "소년", "여인", "사내", "아이", "청년", "노파", "부부", "일행");
    /** 띄어쓰기 두 칸 이상이나 탭으로 나눈 머리({@link #wideName}). 강한 구분이다. */
    private static final Pattern WIDE_HEAD = Pattern.compile("(\\S{1,8})(\\s+)(?=\\S)");
    /** 마침표·서술 끝으로 닫힌 줄. */
    private static final Pattern CLOSED = Pattern.compile(".*(?:[.。]|다|음|함|중)[\"”’')）]*");
    /** 서술 지문 끝 — 「~한다.」「~선다.」「~있다.」 */
    private static final Pattern NARRATIVE = Pattern.compile(".*(?:[는ㄴ]다|한다|있다|없다|된다|본다|간다|온다|선다|앉는다|든다|난다|진다|켠다|끈다)[.。]?[\"”’']?");
    /** 대사 말투 끝말 — {@link #speechEnd}. */
    private static final List<String> SPEECH_ENDINGS = List.of("♪", "요", "야", "아", "어", "여", "해", "워", "와", "라", "냐", "지", "니", "까", "네",
            "래", "게", "줘", "자", "죠", "군", "구나", "거든", "잖아", "라고", "는데", "는걸", "ㅋ", "ㅎ", "니다", "시오");
    private static final Pattern NUMBER_ONLY = Pattern.compile("\\d{1,3}");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** 「[페이지] 12」처럼 쪽을 대괄호로 적은 줄. */
    private static final Pattern BRACKET_PAGE = Pattern.compile("\\[[^\\]]{1,10}]\\s*\\d{1,4}\\s*");
    /** 「[막] 1장」「[씬 3]」처럼 장면을 대괄호로 적은 줄. */
    private static final Pattern BRACKET_SCENE = Pattern.compile("\\[\\s*+(?:막|장|씬|장면|scene|act)\\s*+[0-9]*+\\s*+]\\s*+.*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** 블록 이름 줄: 짧은 이름 하나(괄호 꼬리 허용 — 「민수 (V.O.)」). */
    private static final Pattern NAME_LINE = Pattern.compile("([\\p{L}\\p{N}][\\p{L}\\p{N} ]{0,10}?)\\s*(?:[(（][^)）]{1,12}[)）])?");
    /** 문장으로 끝나거나 말을 담은 글 — 이름이 아니다. */
    private static final Pattern SENTENCE_END = Pattern.compile(".*[.?!…。~,]$");
    /** 줄 앞에 자주 오지만 배역 이름이 아닌 말. */
    private static final Set<String> NOT_NAMES = Set.copyOf(List.of(
            "아니", "아니야", "아냐", "그래", "그래서", "그럼", "그러면", "그런데", "근데", "그리고", "그러나", "하지만", "그냥", "그게",
            "그거", "이거", "저거", "이건", "그건", "저건", "네", "예", "응", "어", "아", "야", "왜", "뭐", "뭘", "진짜", "정말", "지금",
            "오늘", "내일", "어제", "내가", "나는", "난", "너는", "넌", "우리", "우린", "저는", "전", "제가", "당신", "자네", "너", "나",
            "저", "제", "그", "그녀", "이", "좀", "잠깐", "제발", "다시", "또", "아직", "벌써", "이제", "그때", "여기", "거기", "저기",
            "어디", "언제", "누가", "무슨", "어떻게", "왜요", "네가", "니가", "내", "다", "더", "안", "못", "잘", "참", "혹시",
            "그러니까", "그니까", "있잖아", "알았어", "모르겠어", "괜찮아", "미안해", "고마워", "어머", "어머나", "아이고", "음", "흠",
            "(사이)", "사이", "암전", "조명", "음악", "효과", "소리", "다음", "처음", "마지막", "모두", "다들", "함께", "같이",
            "페이지", "쪽", "막", "장", "씬", "장면", "page", "scene", "act", "주", "참고", "각주", "메모", "노트",
            // 2026-11-21 희곡 43편 재생에서 배역으로 잘못 받은 흔한 말
            "이런", "그런", "저런", "잠시", "갑자기", "물론", "첫째", "둘째", "셋째", "여긴", "거긴", "저긴", "모든", "어떤", "다른", "방금",
            "일단", "먼저", "처음엔", "한동안", "아무튼", "점점", "어둠", "때", "이때", "그동안", "노래", "장소", "배역", "부분", "문득", "자꾸만",
            "원래", "그렇게", "이렇게", "저렇게", "둘이", "둘", "셋", "넷", "한", "두", "세", "첫", "빈", "오전", "오후", "순간", "결국", "드디어",
            "마침내", "천천히", "조용히", "서서히", "계속", "여전히", "혼자", "서로", "무대", "객석", "관객", "침묵", "정적", "음향", "효과음",
            "전환", "끝", "그날", "곧", "모두들", "전원", "조금", "잠깐만", "어디서", "어디에선가", "열심히", "시간이", "한국", "서울", "고향",
            "사람들", "아이들", "우리도", "나도", "제일", "공연", "등장인물", "제목", "그곳", "이곳", "저곳", "온갖"));

    private RuleSplit() {
    }

    /** 확신하는 줄만 답한 결과. */
    static Result of(List<NumberedLine> lines) {
        lines = untab(lines);
        Text text = new Text(lines);
        Map<Integer, Row> rows = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();

        // 1. 등장인물 소개(머리줄 + 이어지는 소개 줄, 또는 「등장인물: 하람, 보라」 한 줄)
        Set<Integer> cast = castSection(text, names);
        Set<String> castNames = Set.copyOf(names);

        // 2. 반복 머리글: 숫자를 # 로 바꿔 같은 글이 첫 줄과 같거나, 숫자가 든 글이 세 번 이상
        Map<String, Integer> repeats = new HashMap<>();
        for (int i = 0; i < text.size(); i++) {
            if (!text.blank(i)) repeats.merge(digitless(text.get(i)), 1, Integer::sum);
        }
        int firstIndex = text.firstContent();
        // 첫 줄이 제목처럼 혼자 떨어져 있을 때만 그 글의 반복을 머리글로 본다 — 첫 줄이 블록 이름(「수아」)인 대본이 있다
        boolean titleFirst = firstIndex >= 0 && (!text.adjacent(firstIndex, firstIndex + 1)
                || matcher(PAGE, text.get(firstIndex + 1)).matches());
        String firstKey = titleFirst ? digitless(text.get(firstIndex)) : null;

        // 3. 머리 후보를 세어 배역을 모은다(나온 순서를 지킨다)
        Map<String, Integer> colon = new LinkedHashMap<>();
        Map<String, Integer> bracket = new LinkedHashMap<>();
        Map<String, Integer> period = new LinkedHashMap<>();
        Map<String, Integer> hangulPeriod = new LinkedHashMap<>();
        Map<String, Integer> standalone = new LinkedHashMap<>();
        Set<String> headerish = new HashSet<>();
        Map<String, Integer> nearPage = new HashMap<>();
        Map<String, Integer> first = new LinkedHashMap<>();
        Map<String, Integer> labeled = new LinkedHashMap<>();
        Map<String, Integer> tab = new LinkedHashMap<>();
        Map<String, Integer> wide = new LinkedHashMap<>();
        Map<String, Integer> groupHeads = new LinkedHashMap<>();
        // 두세 낱말 머리(「피해 학생」「가해 학생 1」)와 그 묶음 + 조사로 시작하는 줄, 줄 앞 첫 낱말 횟수({@link #phraseNames})
        Map<String, Integer> phraseHeads = new LinkedHashMap<>();
        Map<String, Integer> phraseSubjects = new HashMap<>();
        Map<String, Integer> firstWords = new HashMap<>();
        // 띄어쓰기 첫 낱말 뒤가 서술인 줄 수({@link #mostlyTold})
        Map<String, Integer> firstTold = new HashMap<>();
        // 배우 표기 앞 이름(「피해 학생 소은 배우 …」의 「피해 학생」)
        Set<String> creditHeads = new LinkedHashSet<>();
        Set<String> startSeen = new HashSet<>();
        int nonEmpty = text.contentCount();
        // 글자 사이를 띄운 이름: 줄 앞 한 글자씩 띄운 글의 앞부분(2글자 이상)을 이어 붙여 센다
        Map<String, Integer> spacedCount = new LinkedHashMap<>();
        for (int i = 0; i < text.size(); i++) {
            if (cast.contains(i) || text.blank(i)) continue;
            for (String joined : spacedPrefixes(text.get(i))) spacedCount.merge(joined, 1, Integer::sum);
        }
        Set<String> spacedNames = new LinkedHashSet<>();
        spacedCount.forEach((name, n) -> {
            if (n >= SPACE_HEAD_MIN && n * 50 >= nonEmpty && hangulName(name) && name.length() >= 2) spacedNames.add(name);
        });
        // 더 긴 이름이 절반 이상 같이 나오면 짧은 쪽은 그 앞부분일 뿐이다(「아비게」↔「아비게일」)
        Set<String> spacedAll = Set.copyOf(spacedNames);
        spacedNames.removeIf(name -> spacedAll.stream().anyMatch(other -> other.length() > name.length() && other.startsWith(name)
                && spacedCount.get(other) * 2 >= spacedCount.get(name)));
        HeadShape shape = headShape(text, lines);
        // 대본의 머리 모양(들여쓰기 칸)에 놓인 번호 머리 — 아래 번호 배역 가족에서 한 번만 나와도 받는다
        Set<String> labeledAtHead = new HashSet<>();
        for (int i = 0; i < text.size(); i++) {
            if (cast.contains(i) || text.blank(i)) continue;
            String t = text.get(i);
            // 쪽 번호 옆에서 숫자만 바뀌며 되풀이되는 머리글(「○○대학교 26-2 공연」)은 머리 후보로 세지 않는다 — 그 첫 낱말이 배역이 되면
            // 아래 반복 머리글 판정도 「아는 이름으로 시작하는 줄」이라 비껴갔다
            if (i != firstIndex && pageHeader(text, i, repeats)) continue;
            String name = colonName(t);
            if (name != null) colon.merge(name, 1, Integer::sum);
            name = group(BRACKET_HEAD, t);
            if (name != null && nameLike(name)) bracket.merge(name, 1, Integer::sum);
            name = group(PERIOD_HEAD, t);
            if (name != null) period.merge(name, 1, Integer::sum);
            name = group(HANGUL_PERIOD_HEAD, t);
            if (name != null && nameLike(name)) hangulPeriod.merge(name, 1, Integer::sum);
            name = standaloneName(t);
            if (name != null && text.adjacent(i, i + 1) && standaloneName(text.get(i + 1)) == null) {
                standalone.merge(name, 1, Integer::sum);
                // 쪽 번호 옆이나 반복 머리글 자리의 짧은 줄은 이름이 아니라 머리글이다. 쪽 번호 옆은 그 이름 줄의 절반 이상일 때만 —
                // 블록 대본에서 쪽이 바뀌는 자리에 마침 온 이름 줄 하나로 그 이름이 머리글이 되어 블록 판정이 깨졌다(2026-11-21 운영 대본)
                if (pageNear(text, i)) nearPage.merge(name, 1, Integer::sum);
                if (i != firstIndex && digitless(t).equals(firstKey)) headerish.add(name);
                if (i == firstIndex && titleFirst) headerish.add(name);
            }
            name = group(SPACE_HEAD, t);
            boolean spacedLine = spacedPrefixes(t).stream().anyMatch(spacedNames::contains);
            // 문장 중간에서 끊긴 줄 다음 줄의 첫 낱말(PDF 의 「고」「게」)은 이름 후보로 세지 않는다. 화면 폭 기준(앞 줄이 폭까지 찼을 때만)으로
            // 좁히면 놓친 이름은 되찾지만 가짜 이름이 더 들어와 운영 대본 일치가 75.8→75.1% 로 떨어졌다(2026-11-21) — 끝 부호 기준을 둔다.
            boolean cut = i > 0 && text.adjacent(i - 1, i) && !matcher(TERMINAL, text.get(i - 1)).matches();
            // 머리 모양이 분명한 대본에서 그 모양이 아닌 줄의 첫 낱말은 세지 않는다 — 횟수만으로 새 이름이 되지 않게({@link #headShape})
            if (name != null && nameLike(name) && !spacedLine && !cut && shape.fits(i, name)) {
                first.merge(name, 1, Integer::sum);
                if (toldRest(t.substring(name.length()).strip())) firstTold.merge(name, 1, Integer::sum);
            }
            // 첫 낱말은 끊긴 줄 다음 줄도 센다 — 쪽 번호 밑 「민수 오늘 …」을 빼고 세면 남은 「민수 늦지 마.」가 그 낱말 줄의 전부가 되어 「민수 늦지」가
            // 이름이 됐다
            int gap = t.indexOf(' ');
            // 배우 표기는 그 배역이 처음 줄 앞에 나온 줄에만 본다 — 뒤 대사의 「연극 배우 했잖아」는 표기가 아니다
            String credited = !spacedLine && !cut ? group(CREDIT_HEAD, t) : null;
            if (credited != null && phraseWords(credited) && !startSeen.contains(credited)) creditHeads.add(credited);
            if (gap > 0) {
                firstWords.merge(t.substring(0, gap), 1, Integer::sum);
                startSeen.add(t.substring(0, gap));
            }
            if (!spacedLine && !cut) {
                for (String phrase : phrases(t, false)) {
                    phraseHeads.merge(phrase, 1, Integer::sum);
                    startSeen.add(phrase);
                }
                for (String phrase : phrases(t, true)) phraseSubjects.merge(phrase, 1, Integer::sum);
            }
            if (name != null && GROUP_SPEAKERS.contains(name) && !cut) groupHeads.merge(name, 1, Integer::sum);
            Matcher numbered = matcher(LABELED_HEAD, t);
            if (numbered.lookingAt() && !cut && numbered.group(1).length() > 1) {
                labeled.merge(numbered.group(1), 1, Integer::sum);
                if (shape.indentFits(i)) labeledAtHead.add(numbered.group(1));
            }
            name = group(TAB_HEAD, t);
            if (name != null && nameLike(name.strip())) tab.merge(name.strip(), 1, Integer::sum);
            name = wideName(t);
            if (name != null && nameLike(name)) wide.merge(name, 1, Integer::sum);
        }
        nearPage.forEach((name, n) -> { if (n * 2 >= standalone.get(name)) headerish.add(name); });
        String firstLine = firstIndex < 0 ? "" : text.get(firstIndex);
        // 쌍점·대괄호·대문자 머리가 대본의 주된 모양이면 한 번만 말하는 배역도 받는다 — 첫 줄만 빼고(「독백: 문 앞에서」 같은 제목)
        boolean colonFormat = dominant(colon, nonEmpty);
        boolean bracketFormat = dominant(bracket, nonEmpty);
        // 한글 이름 + 마침표: 세 번 넘게 나온 이름 둘 이상이 글 줄의 30% 이상이면 주된 모양이다
        Map<String, Integer> hangulHeads = new LinkedHashMap<>();
        hangulPeriod.forEach((name, n) -> { if (n >= 3 && spaceName(name, n)) hangulHeads.put(name, n); });
        boolean hangulPeriodFormat = hangulHeads.size() >= 2 && dominant(hangulHeads, nonEmpty);
        boolean periodFormat = dominant(period, nonEmpty) || hangulPeriodFormat;
        if (hangulPeriodFormat) hangulPeriod.forEach((name, n) -> { if (n >= 2 && spaceName(name, n)) names.add(name); });
        String firstColon = colonName(firstLine);
        String firstBracket = group(BRACKET_HEAD, firstLine);
        // 세 줄 이하 짧은 글이 전부 「이름: …」이면 첫 줄도 대사다(「독백: 문 앞에서」 제목은 빼고) — 「지수: 안녕⏎민호: 응」 두 줄 대본의 첫 사람이 빠지고 독백이 됐다
        // (2026-11-22 r4 대조)
        int colonTotal = colon.values().stream().mapToInt(Integer::intValue).sum();
        boolean tinyColon = nonEmpty <= 3 && colonTotal == nonEmpty && !colon.containsKey("독백");
        colon.forEach((name, n) -> {
            if (n == 1 && matcher(CREDIT, name).matches()) return;
            if (n >= 2 || castNames.contains(name) || colonFormat && !name.equals(firstColon) && shortName(name)
                    || tinyColon && shortName(name) && nameLike(name)) names.add(name);
        });
        bracket.forEach((name, n) -> {
            if (n >= 2 || castNames.contains(name) || bracketFormat && !name.equals(firstBracket) && shortName(name)) names.add(name);
        });
        period.forEach((name, n) -> { if (n >= 2 || periodFormat) names.add(name); });
        // 탭 머리: 탭 앞 짧은 이름이 주된 모양이면(표에서 옮긴 대본) 탭 앞을 이름으로 받는다
        boolean tabFormat = dominant(tab, nonEmpty);
        // 탭은 강한 구분이라 두 번 이상 나온 탭 앞 이름도 받는다(2026-11-21: 「7번 배심원⇥」을 못 받아 배심원 대사가 경비 대사로 붙었다)
        tab.forEach((name, n) -> { if ((tabFormat || n >= 2 || castNames.contains(name)) && !headerish.contains(name)) names.add(name); });
        // 블록: 서로 다른 이름 둘 이상이 각각 두 번 이상 이름 줄로 나와야 블록 대본이다. 쌍점·대괄호·대문자·탭이 주된 대본은 아니다.
        // 긴 대본은 대사가 길어 이름 줄 비율이 낮다 — 비율이 아니라 횟수로 본다(2026-11-19 재생: 소개에 이름 하나만 잡힌 블록 대본에서
        // 다른 인물 이름 줄이 앞 사람 대사로 이어 붙었다).
        Map<String, Integer> standaloneAll = Map.copyOf(standalone);
        headerish.removeAll(castNames);
        standalone.keySet().removeAll(headerish);
        long repeatedNames = standalone.values().stream().filter(n -> n >= 2).count();
        int blockTotal = standalone.values().stream().mapToInt(Integer::intValue).sum();
        // 띄어쓰기 머리가 이름 줄보다 훨씬 많으면(세 배) 블록이 아니다 — 소개·장면 머리에 이름만 쓴 줄 몇 개로 블록이 되어 띄어쓰기 이름을
        // 아예 보지 않던 자리다(2026-11-21 운영 대본: 블록으로 판정돼 배역 0 인 띄어쓰기 대본 34편)
        int spaceHeads = first.entrySet().stream().filter(e -> e.getValue() >= SPACE_HEAD_MIN && spaceName(e.getKey(), e.getValue()))
                .mapToInt(Map.Entry::getValue).sum();
        boolean blockFormat = !colonFormat && !bracketFormat && !periodFormat && !tabFormat && repeatedNames >= 2 && blockTotal >= 4
                && spaceHeads <= blockTotal * 3;
        standalone.forEach((name, n) -> {
            if (castNames.contains(name) || blockFormat && n >= 2) names.add(name);
        });
        // 대괄호 이름 줄(「[브래든]」 다음 줄에 대사): 서로 다른 이름 둘 이상이 각각 두 번 이상, 모두 넷 이상 나오면 블록 이름이다.
        // 괄호뿐인 줄이라 지문으로 읽혀 대사가 앞 사람 것으로 붙던 자리다(2026-11-21 뮤지컬 대본).
        Map<String, Integer> bracketLines = new LinkedHashMap<>();
        for (int i = 0; i < text.size(); i++) {
            if (cast.contains(i) || !text.adjacent(i, i + 1)) continue;
            String name = bracketLineName(text.get(i));
            if (name != null && bracketLineName(text.get(i + 1)) == null && !matcher(PAREN_ONLY, text.get(i + 1)).matches()) {
                bracketLines.merge(name, 1, Integer::sum);
            }
        }
        Set<String> bracketBlocks = new HashSet<>();
        if (bracketLines.values().stream().filter(n -> n >= 2).count() >= 2 && bracketLines.values().stream().mapToInt(Integer::intValue).sum() >= 4) {
            bracketLines.forEach((name, n) -> { if (n >= 2 || castNames.contains(name)) bracketBlocks.add(name); });
            names.addAll(bracketBlocks);
        }
        // 「이름 + 띄어쓰기」: 다른 모양이 주된 대본이 아니면 자주 줄 앞에 나오는 이름을 받는다 — 둘 이상이거나 소개가 있을 때만.
        // 블록 대본에서 받으면 블록 대사의 첫 낱말(「다음 줄까지 …」의 「다음」)이 배역이 된다.
        if (!colonFormat && !bracketFormat && !periodFormat && !blockFormat && !tabFormat) {
            Set<String> before = Set.copyOf(names);
            // 두세 낱말 머리를 받으면 그 첫 낱말(「피해 학생」의 「피해」)은 이름이 아니다
            Set<String> phrased = phraseNames(phraseHeads, phraseSubjects, firstWords, nonEmpty);
            // 배역 첫 대사에 배우를 적은 대본(「이전 학교 교사 도현 배우 …」)은 표기가 둘 이상이면 그 앞이 이름이다 — 한 번만 나온 배역도 받는다. 여러
            // 낱말이면 그 첫 낱말로 시작한 줄의 80% 이상이 이 묶음이어야 한다 — 「민수 친구 동생 연극 배우 했잖아.」로 주연 「민수」가 빠지지 않게
            if (creditHeads.size() >= 2) {
                for (String credited : creditHeads) {
                    int space = credited.indexOf(' ');
                    int family = 0;
                    for (Map<String, Integer> counts : List.of(phraseHeads, phraseSubjects)) {
                        for (Map.Entry<String, Integer> e : counts.entrySet()) {
                            if (unlabeled(e.getKey()).equals(unlabeled(credited))) family += e.getValue();
                        }
                    }
                    if (space < 0 || family * 10 >= firstWords.getOrDefault(credited.substring(0, space), 0) * 8) phrased.add(credited);
                }
            }
            Set<String> phraseFirsts = new HashSet<>();
            for (String phrase : phrased) if (phrase.indexOf(' ') > 0) phraseFirsts.add(phrase.substring(0, phrase.indexOf(' ')));
            phraseFirsts.removeAll(castNames);
            List<String> candidates = new ArrayList<>();
            for (Map.Entry<String, Integer> e : first.entrySet()) {
                if (!names.contains(e.getKey()) && e.getValue() >= SPACE_HEAD_MIN && e.getValue() * 50 >= nonEmpty
                        && (spaceName(e.getKey(), e.getValue()) || castNames.contains(e.getKey()))
                        && !phraseFirsts.contains(e.getKey()) && !mostlyTold(e.getKey(), first, firstTold, castNames)) {
                    candidates.add(e.getKey());
                }
            }
            candidates.addAll(spacedNames);
            candidates.addAll(phrased);
            if (candidates.size() >= 2 || !castNames.isEmpty()) {
                names.addAll(candidates);
                // 주연이 섰으면 두 번 이상 줄 앞에 나온 이름도 받는다(조연). 조사·어미로 끝나는 낱말은 말이라 뺀다.
                first.forEach((name, n) -> { if (n >= 2 && spaceName(name, n)) names.add(name); });
                // 번호·기호가 붙은 이름(「남자1」「기자 1」)도 두 번 넘게 줄 앞에 나오면 받는다
                labeled.forEach((name, n) -> { if (n >= 2 && !matcher(CREDIT, name).matches()) names.add(name); });
                numberedFamily(labeled, labeledAtHead, names);
                // 띄어쓰기형이 섰으면 두 칸 이상·탭으로 떨어진 머리는 한 번만 나와도 이름이다(조연 「택배」)
                // 두 칸 떨어진 머리라도 인용 끝말(「켜야한다고」)로 끝나면 끊긴 말 조각이다(2026-11-24 운영 대본). 「페르난도」「위고」 같은 이름은 받는다.
                wide.forEach((name, n) -> { if (hangulName(name) && !matcher(CREDIT, name).matches() && !quoteEnd(name)) names.add(name); });
                // 여럿이 함께 하는 말(「모두 안녕!」)도 두 번 넘게 줄 앞에 나오면 배역이다. 서술(「모두 퇴장한다.」)은 줄 판정에서 지문으로 간다.
                groupHeads.forEach((name, n) -> { if (n >= 2) names.add(name); });
            }
            // 위 조연 받기가 다시 넣은 두세 낱말 머리의 첫 낱말과, 뒤가 거의 늘 서술인 첫 낱말(「통화가 끝난다.」「학교 종소리가 들린다.」)은 뺀다
            // (SOMA-1434: 지문 첫 낱말이 배역 「통화가」「학교」「극장」이 됐다). 글자 사이를 띄운 이름·넓은 칸 머리는 대사 줄이 따로 세어지니 묻지 않는다.
            names.removeIf(name -> !before.contains(name) && (phraseFirsts.contains(name)
                    || !spacedNames.contains(name) && !wide.containsKey(name) && mostlyTold(name, first, firstTold, castNames)));
        }
        // 이미 배역인 이름에 조사 한 글자가 붙은 이름은 서술의 주어다(「유현이 …」「미유키가 …」「미유키의 …」, 2026-11-24 운영 대본).
        // 소개에 적힌 이름은 그대로 둔다.
        Set<String> base = Set.copyOf(names);
        names.removeIf(name -> !castNames.contains(name) && particled(name, base));

        // 4. 줄마다 판정
        String block = null;
        boolean unknownBlock = false;
        int parenUntil = -1;
        boolean seenBody = false;
        int previous = -1;
        int[] hits = new int[Format.values().length];
        Set<Integer> pages = pageNumbers(text);
        for (int i = 0; i < text.size(); i++) {
            int no = lines.get(i).no();
            if (text.blank(i)) {
                rows.put(no, row(no, Kind.IGNORE));
                continue;
            }
            String t = text.get(i);
            boolean afterGap = previous < 0 || !text.adjacent(previous, i);
            int before = previous;
            previous = i;
            if (afterGap) {
                block = null;
                unknownBlock = false;
            }
            if (cast.contains(i)) {
                rows.put(no, row(no, Kind.CAST));
                continue;
            }
            if (matcher(PAGE, t).matches() && !spokenNumber(text, i, names, pages) || matcher(BRACKET_PAGE, t).matches()
                    || matcher(IGNORABLE, t).matches()) {
                rows.put(no, row(no, Kind.IGNORE));
                continue;
            }
            // 여러 줄에 걸친 괄호 지문 — 여는 줄부터 닫는 줄까지(「/」로 나눈 노랫말 괄호는 빼고). 빈 줄 없이 네 줄 안에 닫혀야 한다 —
            // 닫는 괄호를 빠뜨린 줄이 뒤를 전부 지문으로 삼키지 않게.
            if (parenUntil >= i) {
                rows.put(no, row(no, Kind.DIRECTION));
                continue;
            }
            int closing = opensParen(t) ? parenClose(text, i) : -1;
            if (closing > i) {
                rows.put(no, row(no, Kind.DIRECTION));
                parenUntil = closing;
                continue;
            }
            String key = digitless(t);
            boolean knownStart = names.contains(standaloneName(t)) || head(t, names) != null;
            // 반복 머리글: 제목 줄의 반복이거나, 쪽 번호 바로 옆에서 숫자만 바뀌며 세 번 이상 나오는 줄
            if (i != firstIndex && !knownStart && (key.equals(firstKey) && repeats.get(key) >= 2
                    || hasDigit(t) && repeats.get(key) >= 3 && between(t, 4, 60) && pageNear(text, i))) {
                rows.put(no, row(no, Kind.IGNORE));
                continue;
            }
            if (scene(t)) {
                rows.put(no, row(no, Kind.SCENE));
                block = null;
                seenBody = true;
                continue;
            }
            String credit = colonName(t);
            boolean creditLine = credit != null && matcher(CREDIT, credit).matches() && !names.contains(credit);
            if (!seenBody && (creditLine || i - Math.max(firstIndex, 0) < 5 && matcher(AUTHOR, t).matches() && !names.contains(credit))) {
                rows.put(no, row(no, Kind.TITLE));
                continue;
            }
            String bracketLine = bracketLineName(t);
            if (bracketLine != null && bracketBlocks.contains(bracketLine) && text.adjacent(i, i + 1)) {
                rows.put(no, row(no, Kind.IGNORE));
                block = bracketLine;
                hits[Format.BLOCK.ordinal()]++;
                seenBody = true;
                continue;
            }
            if (matcher(PAREN_ONLY, t).matches()) {
                // 「(가자! / 저 끝까지 / …)」 노랫말은 대사다 — full 이 정한다
                if (!lyrics(t)) rows.put(no, row(no, Kind.DIRECTION));
                continue;
            }
            if (matcher(STAGE, t).matches() && !names.contains("무대")) {
                rows.put(no, row(no, Kind.DIRECTION));
                block = null;
                continue;
            }
            String nameLine = standaloneName(t);
            if (nameLine != null && names.contains(nameLine) && text.adjacent(i, i + 1)) {
                rows.put(no, row(no, actionParen(t) ? Kind.DIRECTION : Kind.IGNORE));
                block = nameLine;
                hits[Format.BLOCK.ordinal()]++;
                seenBody = true;
                continue;
            }
            // 블록 대본에서 받지 않은 이름 같은 줄(한 번만 나온 조연 등): 그 줄과 이어지는 줄은 full 이 정한다
            if (blockFormat && nameLine != null && text.adjacent(i, i + 1) && standaloneName(text.get(i + 1)) == null) {
                block = null;
                unknownBlock = true;
                continue;
            }
            Head head = head(t, names);
            if (head != null) {
                String body = t.substring(Math.min(t.length(), head.header.strip().length())).strip();
                // 「댄 :」처럼 이름 뒤가 부호뿐인 줄은 다음 줄에 대사를 두는 이름 줄이다
                if (matcher(MARKS_ONLY, body).matches()) {
                    rows.put(no, row(no, Kind.IGNORE));
                    block = text.adjacent(i, i + 1) ? head.name : null;
                    unknownBlock = false;
                    seenBody = true;
                    continue;
                }
                // 「노인 (천천히 일어선다)」처럼 이름 뒤가 괄호뿐이거나, 「현정(유진), …」처럼 괄호 뒤에 쉼표가 오면 그 사람의 행동 지문이다
                if (matcher(PAREN_ONLY, body).matches() || matcher(PAREN_COMMA, body).matches()) {
                    rows.put(no, row(no, Kind.DIRECTION));
                    block = null;
                    unknownBlock = false;
                    seenBody = true;
                    continue;
                }
                // 「이름 + 띄어쓰기」 머리 뒤가 서술(「레베카 일어선다.」)이면 이름으로 시작하는 지문일 수 있다 — full 이 정한다
                if (head.format == Format.SPACE && narrative(body)) {
                    block = null;
                    unknownBlock = false;
                    seenBody = true;
                    continue;
                }
                rows.put(no, new Row(no, Kind.DIALOGUE, head.name, head.header));
                block = null;
                unknownBlock = false;
                seenBody = true;
                hits[head.format.ordinal()]++;
                continue;
            }
            if (unknownBlock) {
                continue;
            }
            if (block != null) {
                // 블록 안에서 처음 보는 이름 같은 줄(이름 줄로 두 번 이상 나온 글)은 다른 사람의 이름 줄일 수 있다 — 블록을 끊고 full 이 정한다
                if (nameLine != null && standaloneAll.getOrDefault(nameLine, 0) >= 2) {
                    block = null;
                    continue;
                }
                rows.put(no, new Row(no, Kind.DIALOGUE, block, ""));
                continue;
            }
            // 대사 앞의 첫 줄은 제목이다 — 짧고, 이름 머리가 아니고, 대사 말투가 아니고, 다음 줄과 떨어져 있거나 다음 줄이 쪽 번호·작가·소개·장면일 때.
            // 바로 대사로 시작하는 대본의 첫 줄을 제목으로 빼던 자리다(2026-11-21 정답 셋 오류 8지점).
            boolean titleShape = !text.adjacent(i, i + 1) || i + 1 < text.size() && (matcher(PAGE, text.get(i + 1)).matches()
                    || matcher(AUTHOR, text.get(i + 1)).matches() || matcher(CAST_HEADER, text.get(i + 1)).matches() || scene(text.get(i + 1)));
            if (!seenBody && i == firstIndex && t.codePointCount(0, t.length()) <= 40 && !speechEnd(t) && titleShape) {
                rows.put(no, row(no, Kind.TITLE));
                continue;
            }
            // 머리 없는 줄: 바로 앞이 대사이고 빈 줄 없이 이어지면 대사의 이어지는 줄일 수 있다 — 판단하지 않는다
            if (!afterGap && before >= 0 && previousDialogue(rows, lines.get(before).no())) {
                continue;
            }
            // 머리 모양이 분명한 대본에서 따로 떨어진 머리 없는 줄은 지문 말투일 때만 지문이다. 대사 말투(?·!·「~요」)거나 애매하면
            // full 이 정한다 — 빈 줄 뒤에 이어 쓴 대사를 지문으로 단정하던 자리다(2026-11-19 재생: 지문→대사 3만 8천 줄).
            if (!names.isEmpty() && directionLike(withoutTailParen(t))) {
                rows.put(no, row(no, Kind.DIRECTION));
            }
        }
        Set<String> speakers = new HashSet<>();
        for (Row row : rows.values()) {
            if (row.kind() == Kind.DIALOGUE) speakers.add(row.speaker());
        }
        List<String> roster = names.stream().filter(speakers::contains).toList();
        return new Result(rows, roster, format(hits));
    }

    // ── 풀규칙 ─────────────────────────────────────

    /**
     * 풀규칙 (SOMA-1090): 모든 줄에 답한다. {@link ScriptSplit} 이 이 결과로 대본을 나눈다.
     * {@link #of}가 답한 줄은 그대로 두고, 비운 줄을 정해진 규칙으로 채운다 — 대사에 바로 이어지는 줄은 서술이면 지문·아니면 앞 사람 대사, 모르는 이름 줄(블록·쌍점·대괄호)은 새 배역, 비운 줄 앞에
     * 두 번 이상 나온 이름 같은 낱말도 배역, 떨어진 줄은 서술이면 지문·아니면 앞 사람 대사. 이름을 하나도 못 찾으면 서술이 대부분인 글은 대본이
     * 아니라고 보고(대사 0), 아니면 한 사람 독백({@link Monologue#PLACEHOLDER})으로 본다.
     *
     * @param rejectProse 이름을 못 찾은 산문을 대본 아님(대사 0)으로 둘지. 사용자가 「그래도 나누기」를 골랐으면 false — 한 사람 독백으로 본다.
     */
    public static Result full(List<NumberedLine> lines, boolean rejectProse) {
        return full(lines, rejectProse, true);
    }

    static Result full(List<NumberedLine> lines, boolean rejectProse, boolean mergeSurnames) {
        lines = untab(lines);
        Result base = of(lines);
        boolean blockFormat = base.format() == Format.BLOCK;
        Text text = new Text(lines);
        Map<Integer, Row> rows = new LinkedHashMap<>(base.rows());
        castArea(text, lines, rows);
        castDescriptions(text, lines, rows);
        Set<String> known = new LinkedHashSet<>(base.roster());
        Map<String, Integer> fresh = new HashMap<>();
        Map<String, Integer> freshTold = new HashMap<>();
        Set<String> colonSeen = new HashSet<>();
        Map<String, Map<String, Integer>> marked = new HashMap<>();
        Map<String, Integer> colonLines = new LinkedHashMap<>();
        HeadShape shape = headShape(text, lines);
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i) || rows.containsKey(lines.get(i).no())) continue;
            String colonHead = colonName(text.get(i));
            if (colonHead == null) colonHead = markName(text.get(i));
            if (colonHead != null) colonSeen.add(colonHead);
            if (i > 0 && text.adjacent(i - 1, i) && !matcher(TERMINAL, text.get(i - 1)).matches()) continue;
            String name = leadingName(text.get(i));
            // 띄어쓰기 첫 낱말은 대본의 머리 모양 줄에서만 센다({@link #headShape}) — 쌍점·번호 머리는 그대로
            boolean plainWord = name != null && colonHead == null && matcher(HANGUL_WORD, name).matches();
            if (name != null && (!plainWord || shape.fits(i, name))) {
                fresh.merge(name, 1, Integer::sum);
                if (plainWord && toldRest(text.get(i).substring(name.length()).strip())) freshTold.merge(name, 1, Integer::sum);
            }
            Matcher sep = matcher(SEP_HEAD, text.get(i));
            if (sep.lookingAt() && sepName(sep.group(1), sep.group(2))) {
                marked.computeIfAbsent(sep.group(2), key -> new HashMap<>()).merge(sep.group(1), 1, Integer::sum);
            }
            Matcher alone = matcher(COLON_LINE, text.get(i));
            if (alone.matches() && standaloneName(alone.group(1).strip()) != null && text.adjacent(i, i + 1)) {
                colonLines.merge(standaloneName(alone.group(1).strip()), 1, Integer::sum);
            }
        }
        // 「낱말 + 같은 구분 부호」 머리(「혜정 - 살려줘」「태하/ 그럼」「장영철) 안녕」「1 : 너」): 한 부호 뒤에 서로 다른 이름 둘 이상이 각각 두 번
        // 이상, 모두 세 번 넘게 줄 앞에 나오면 그 부호 머리를 받는다
        Set<String> markedNames = new HashSet<>();
        marked.forEach((mark, heads) -> {
            if (heads.values().stream().filter(n -> n >= 2).count() >= 2 && heads.values().stream().mapToInt(Integer::intValue).sum() >= 3) {
                heads.forEach((name, n) -> { if (n >= 2) markedNames.add(name); });
            }
        });
        known.addAll(markedNames);
        // 「여자:」만 있는 줄 다음 줄에 대사(쌍점 블록): 서로 다른 이름 둘 이상이 각각 두 번 이상
        if (colonLines.values().stream().filter(n -> n >= 2).count() >= 2) {
            colonLines.forEach((name, n) -> { if (n >= 2) known.add(name); });
        }
        // 숫자만 쓴 배역(「1 응? 뭐가?」「4 야.」): 서로 다른 숫자 셋 이상이 각각 세 번 이상 줄 앞에 나와야 받는다
        Map<String, Integer> numbers = new LinkedHashMap<>();
        fresh.forEach((name, n) -> { if (matcher(SHORT_NUMBER, name).matches() && n >= 3) numbers.put(name, n); });
        fresh.keySet().removeIf(name -> matcher(SHORT_NUMBER, name).matches());
        if (numbers.size() >= 3) known.addAll(numbers.keySet());
        fresh.forEach((name, n) -> {
            // 쌍점·대괄호·번호 이름은 두 번, 줄 앞 첫 낱말은 띄어쓰기 이름 기준({@link #spaceName})
            boolean strongHead = !matcher(HANGUL_WORD, name).matches() || colonSeen.contains(name);
            boolean particled = name.length() >= 2 && known.contains(name.substring(0, name.length() - 1))
                    && "이가은는을를도의와과랑".indexOf(name.charAt(name.length() - 1)) >= 0;
            // 받은 두세 낱말 이름의 첫 낱말(「피해 학생」의 「피해」)과 뒤가 거의 늘 서술인 첫 낱말(「통화가 끝난다.」)은 배역이 아니다(SOMA-1434)
            boolean phraseFirst = known.stream().anyMatch(other -> other.startsWith(name + " "));
            if (!strongHead && (phraseFirst || mostlyTold(name, fresh, freshTold, Set.of()))) return;
            if (!particled && (strongHead ? n >= 2 : spaceName(name, n))) known.add(name);
        });
        boolean prose = rejectProse && known.isEmpty() && proseLike(text);
        boolean monologue = known.isEmpty() && !prose;
        // 독백 화자: 맨 위 세 줄 안에 이름 줄(첫 줄 제목은 빼고)이나 「이름:」만 있는 줄이 있으면 그 이름
        String monologueName = Monologue.PLACEHOLDER;
        if (monologue) {
            int top = firstContent(text);
            Matcher titled = top < 0 ? null : matcher(TITLE_NAME_LINE, text.get(top));
            if (titled != null && titled.matches() && nameLike(titled.group(1))) {
                monologueName = titled.group(1);
                rows.put(lines.get(top).no(), row(lines.get(top).no(), Kind.TITLE));
            }
        }
        if (monologue && monologueName.equals(Monologue.PLACEHOLDER)) {
            int seen = 0;
            for (int i = 0; i < text.size() && seen < 3; i++) {
                if (text.blank(i)) continue;
                seen++;
                String t = text.get(i);
                String trimmed = t.stripTrailing();
                String alone = trimmed.endsWith(":") || trimmed.endsWith("：") ? trimmed.substring(0, trimmed.length() - 1).stripTrailing() : t;
                String name = seen > 1 ? standaloneName(alone) : null;
                // 제목 바로 밑에 붙고 뒤가 빈 줄인 이름은 작가다(「<담배의 해로움에 대해>⏎체호프⏎⏎」)
                boolean byline = seen == 2 && i == firstContent(text) + 1 && text.adjacent(i - 1, i) && !text.adjacent(i, i + 1);
                if (name != null && !byline && hangulName(name.replace(" ", ""))) {
                    monologueName = name;
                    rows.put(lines.get(i).no(), row(lines.get(i).no(), Kind.IGNORE));
                    break;
                }
            }
        }

        if (monologue && monologueName.equals(Monologue.PLACEHOLDER)) {
            // 첫 본문 줄들의 탭 머리(「뉴힌⇥(콧수염은 …) 친애하는 …」)
            int seen = 0;
            for (int i = 0; i < text.size() && seen < 12; i++) {
                if (text.blank(i)) continue;
                seen++;
                String tabbed = group(TAB_HEAD, text.get(i));
                if (tabbed != null && nameLike(tabbed.strip()) && hangulName(tabbed.strip())) {
                    monologueName = tabbed.strip();
                    break;
                }
            }
        }

        // 첫 대사(하이브리드가 답한 대사) 앞은 제목·소개·곡 목록 자리다 — 여기서 한 번만 나온 이름 같은 줄은 새 배역이 아니다
        int firstSpeech = -1;
        Map<String, Integer> nameLines = new HashMap<>();
        for (int i = 0; i < text.size(); i++) {
            Row r = base.rows().get(lines.get(i).no());
            if (firstSpeech < 0 && r != null && r.kind() == Kind.DIALOGUE) firstSpeech = i;
            String alone = text.blank(i) ? null : standaloneName(markless(text.get(i)));
            if (alone != null) nameLines.merge(alone, 1, Integer::sum);
        }
        String chain = null;
        String last = null;
        String block = null;
        int previous = -1;
        for (int i = 0; i < text.size(); i++) {
            int no = lines.get(i).no();
            if (text.blank(i)) {
                rows.putIfAbsent(no, row(no, Kind.IGNORE));
                continue;
            }
            boolean adjacent = previous >= 0 && text.adjacent(previous, i);
            previous = i;
            if (!adjacent) {
                chain = null;
                block = null;
            }
            String t = text.get(i);
            Row existing = rows.get(no);
            String bracketName = existing == null || existing.kind() != Kind.DIALOGUE ? bracketNameLine(t, known) : null;
            if (bracketName != null) {
                // 「[민수]」만 있는 줄 — 다음 줄부터 그 사람 대사다(쌍점 대본 안에 섞인 블록 머리)
                rows.put(no, row(no, Kind.IGNORE));
                block = bracketName;
                chain = null;
                continue;
            }
            // 짧은 무대 신호(「사이.」「암전」「지해 천천히 퇴장.」)는 블록·앞 사람 대사로 잇지 않고 지문이다
            // 「화면: …」「자막: …」「음악: …」은 화자 자리에 적은 연출 지시다
            boolean screen = matcher(SCREEN_HEAD, t).lookingAt();
            Head cueHead = screen ? null : head(t, known);
            // 「하늘 등장.」처럼 이름 뒤가 무대 신호뿐이어도 지문이다
            boolean cue = matcher(CUE, t).matches() && !addressed(t) && (cueHead == null
                    || matcher(CUE_ONLY, t.substring(Math.min(t.length(), cueHead.header.length())).strip()).matches());
            if ((existing == null || existing.kind() == Kind.DIALOGUE && (existing.header().isEmpty() || screen || cueHead != null))
                    && (screen || cue)) {
                existing = row(no, Kind.DIRECTION);
                rows.put(no, existing);
            }
            // 「(김부장 : 믿어..)」 — 괄호 안에 아는 사람의 쌍점 대사를 적은 줄은 그 사람 대사다
            String quoted = matcher(PAREN_ONLY, t).matches() && (existing == null || existing.kind() == Kind.DIRECTION)
                    ? colonName(t.substring(1, t.length() - 1).strip()) : null;
            if (quoted != null && known.contains(quoted)) {
                existing = new Row(no, Kind.DIALOGUE, quoted, "");
                rows.put(no, existing);
            }
            // 블록 이름 줄 밑의 서술(「카트린, 종이를 다시 넣는다.」)은 그 사람 대사가 아니라 지문이다
            if (existing != null && existing.kind() == Kind.DIALOGUE && existing.header().isEmpty() && toldLine(withoutTailParen(t))) {
                rows.put(no, row(no, Kind.DIRECTION));
                continue;
            }
            // 두세 낱말 배역 이름 + 조사로 시작하는 줄(「피해 학생이 …」「가해 학생 1의 …」)은 그 사람 이야기를 하는 지문이다(SOMA-1434)
            if ((existing == null || existing.kind() == Kind.DIALOGUE) && phraseSubject(t, known)) {
                rows.put(no, row(no, Kind.DIRECTION));
                chain = null;
                block = null;
                continue;
            }
            // 「이름 + 띄어쓰기」 머리 뒤가 서술(「통화가 끝난다. …」)이면 그 사람 대사가 아니라 지문이다 — 하이브리드는 좁은 서술 끝만 보고 대사로 답했다.
            // 괄호 지시는 빼고 본다(「아이들? (흐느끼며 운다)」는 대사다). 대사 말투, 이름 뒤 구분 부호(「뽈리나 - 그런다.」)·탭·두 칸 이상 띄운 머리는 그대로
            // 대사다(SOMA-1434)
            if (existing != null && existing.kind() == Kind.DIALOGUE && !existing.header().isEmpty()) {
                Head spoken = head(t, known);
                if (spoken != null && (t.substring(0, Math.min(t.length(), spoken.header.length() + 1)).indexOf('\t') >= 0
                        || spoken.header.length() - spoken.header.stripTrailing().length() >= 2)) spoken = null;
                String rest = spoken == null ? "" : matcher(PAREN_PART, t.substring(Math.min(t.length(), spoken.header.strip().length()))).replaceAll("").strip();
                if (spoken != null && spoken.format == Format.SPACE && spoken.name.equals(existing.speaker()) && !rest.isEmpty()
                        && Character.UnicodeScript.of(rest.codePointAt(0)) == Character.UnicodeScript.HANGUL && toldRest(rest)) {
                    rows.put(no, row(no, Kind.DIRECTION));
                    chain = null;
                    continue;
                }
            }
            if (existing != null) {
                String alone = existing.kind() == Kind.IGNORE ? standaloneName(markless(t)) : null;
                if (alone != null && (known.contains(alone) || nameLines.getOrDefault(alone, 0) >= 2) && text.adjacent(i, i + 1)) {
                    // 하이브리드가 무시로 둔 이름 줄(두 번 넘게 나온 이름) — 그 밑 줄은 이 사람 블록이다
                    block = alone;
                    known.add(alone);
                    chain = null;
                } else if (existing.kind() == Kind.DIALOGUE) {
                    chain = existing.speaker();
                    last = chain;
                    // 머리 있는 대사 줄은 앞 블록을 끝낸다
                    if (!existing.header().isEmpty()) block = null;
                } else if (existing.kind() != Kind.IGNORE) {
                    // 「민수 (창밖을 본다)」「민수 : (한숨)」 — 지문이지만 다음 줄부터 그 사람 대사다
                    String acting = existing.kind() == Kind.DIRECTION ? actionHeadName(t, known) : null;
                    Handover next = Handover.to(acting, blockFormat);
                    chain = next.chain();
                    block = next.block();
                    if (acting != null) last = acting;
                }
                continue;
            }
            Row filled;
            String acting = null;
            // 이름 뒤에 쌍점·닫는 괄호만 붙은 줄(「민수:」「노아)」)도 블록 이름 줄이다
            String nameLine = standaloneName(markless(t));
            Head head = head(t, known);
            if (head == null) {
                Matcher labeled = matcher(LABELED_HEAD, t);
                if (labeled.lookingAt() && known.contains(labeled.group(1))) head = new Head(labeled.group(1), labeled.group(), Format.SPACE);
            }
            if (head == null) {
                // 구분 부호 머리는 그 부호로 되풀이된 이름만 — 하이브리드({@link #of})는 쓰지 않는다(소개 줄 「하린 - 단짝」이 대사가 된다)
                Matcher marks = matcher(SEP_HEAD, t);
                if (marks.lookingAt() && markedNames.contains(marks.group(1))) head = new Head(marks.group(1), marks.group(), Format.COLON);
            }
            String strong = colonName(t);
            if (strong != null && (strong.contains(" ") || strong.codePointCount(0, strong.length()) > 6)) strong = null;
            if (strong == null) {
                String bracketed = group(BRACKET_HEAD, t);
                strong = bracketed != null && nameLike(bracketed.strip()) ? bracketed.strip() : null;
            }
            // 말투는 끝 괄호 지시(「같이 가자! (손을 내민다)」)를 빼고 본다
            String spoken = withoutTailParen(t);
            String first = group(SPACE_HEAD, t);
            boolean credit = first != null && matcher(CREDIT, first).matches() && !known.contains(first) && t.codePointCount(0, t.length()) <= 30;
            if (prose) {
                filled = row(no, Kind.DIRECTION);
            } else if (matcher(STAGE, t).matches() && !known.contains("무대")) {
                filled = row(no, Kind.DIRECTION);
            } else if (credit) {
                // 대본 끝 크레딧(「연출 홍길동」) — 배역이 아니다
                filled = row(no, Kind.IGNORE);
            } else if (matcher(PAREN_ONLY, t).matches()) {
                String singer = chain != null ? chain : last;
                filled = lyrics(t) && singer != null ? new Row(no, Kind.DIALOGUE, singer, "") : row(no, Kind.DIRECTION);
            } else if (!monologue && nameLine != null && i < firstSpeech && nameLines.getOrDefault(nameLine, 0) <= 1 && !known.contains(nameLine)) {
                filled = row(no, Kind.IGNORE);
                block = null;
                chain = null;
            } else if (!monologue && nameLine != null && text.adjacent(i, i + 1) && standaloneName(text.get(i + 1)) == null) {
                // 모르는 이름 줄 — 블록 형식의 새 배역(행동 괄호가 붙으면 그 줄은 지문)
                filled = row(no, actionParen(t) ? Kind.DIRECTION : Kind.IGNORE);
                block = nameLine;
                known.add(nameLine);
                chain = null;
            } else if (head != null) {
                // 이름 머리가 블록보다 먼저다 — 블록 안에 다른 사람 머리 줄이 오면 그 사람 대사다
                String body = t.substring(Math.min(t.length(), head.header.strip().length())).strip();
                if (matcher(MARKS_ONLY, body).matches()) {
                    rows.put(no, row(no, Kind.IGNORE));
                    block = head.name;
                    chain = null;
                    continue;
                }
                // 「현정(유진), 재킷을 건넨다」처럼 이름 괄호 뒤에 쉼표가 오면 그 사람을 주어로 쓴 지문이다
                filled = matcher(PAREN_ONLY, body).matches() || told(body) || matcher(PAREN_COMMA, body).matches() ? row(no, Kind.DIRECTION)
                        : new Row(no, Kind.DIALOGUE, head.name, head.header);
                block = null;
                if (matcher(PAREN_ONLY, body).matches()) acting = head.name;
            } else if (block != null) {
                filled = toldLine(spoken) ? row(no, Kind.DIRECTION) : new Row(no, Kind.DIALOGUE, block, "");
            } else if (!monologue && strong != null) {
                known.add(strong);
                filled = new Row(no, Kind.DIALOGUE, strong, "");
            } else if (monologue) {
                filled = toldLine(spoken) ? row(no, Kind.DIRECTION) : new Row(no, Kind.DIALOGUE, monologueName, "");
            } else if (chain != null) {
                filled = toldLine(spoken) ? row(no, Kind.DIRECTION) : new Row(no, Kind.DIALOGUE, chain, "");
            } else if (directionLike(spoken) || toldLine(spoken) || last == null) {
                filled = row(no, Kind.DIRECTION);
            } else {
                filled = new Row(no, Kind.DIALOGUE, last, "");
            }
            rows.put(no, filled);
            if (filled.kind() == Kind.DIALOGUE) {
                chain = filled.speaker();
                last = chain;
            } else if (filled.kind() != Kind.IGNORE) {
                chain = null;
            }
            if (acting != null) {
                Handover next = Handover.to(acting, blockFormat);
                chain = next.chain();
                block = next.block();
                last = acting;
            }
        }
        frontMatter(text, lines, rows);
        backMatter(text, lines, rows, base.format());
        scoreLines(text, lines, rows);
        singerLines(text, lines, rows);
        fullNames(rows, text, lines);
        // 글자 사이를 띄운 이름(「칠    수」「에 밀 리」)은 붙여 쓴다 — 머리는 조립이 띄어쓰기 무시로 다시 찾는다
        rows.replaceAll((no, row) -> row.kind() == Kind.DIALOGUE && matcher(LETTER_SPACED, row.speaker()).matches()
                ? new Row(no, Kind.DIALOGUE, CharacterNames.squash(row.speaker()), row.header()) : row);
        Map<String, String> merged = !mergeSurnames ? Map.of()
                : surnameMerges(rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE).map(Row::speaker).toList());
        if (!merged.isEmpty()) {
            rows.replaceAll((no, row) -> row.kind() == Kind.DIALOGUE && merged.containsKey(row.speaker())
                    ? new Row(no, Kind.DIALOGUE, merged.get(row.speaker()), row.header()) : row);
        }
        List<String> roster = new ArrayList<>();
        rows.values().stream().sorted(java.util.Comparator.comparingInt(Row::no)).filter(row -> row.kind() == Kind.DIALOGUE)
                .map(Row::speaker).distinct().forEach(roster::add);
        return new Result(rows, roster, base.format());
    }

    /** 꾸밈이 붙은 등장인물 머리줄 — 「[등장인물]」「<등장인물>」「○ 등장인물」「등장인물들」「### 등장인물」. 줄 전체가 머리여야 한다. */
    private static final Pattern CAST_TITLE = Pattern.compile(
            "(?iu)[\\[<〈《【(（■□○●◆◇▶▷#*·•≫»\\-\\s]*+(?:주요\\s*+)?+(?:등\\s*+장\\s*+인\\s*+물(?:들|\\s*+소개)?+|나오는\\s*+(?:사람들?|이들?|인물들?)|cast|characters)"
                    + "\\s*+[\\]>〉》】)）≪«]?+\\s*+");
    /**
     * 소개 묶음 뒤 본문이 시작하는 머리 — 무대·때·곳 설명(「무대, …」「때: …」), 노래 번호(「M01.」「NO.01」), 「Prologue」「Opening」, 괄호 지문.
     * 여기서 소개가 끝난다.
     */
    private static final Pattern SETTING_HEAD = Pattern.compile(
            "(?iu)[\\[<〈《【(（■□○●◆◇▶▷#*·•\\-\\s]*+(?:(?:무대|때|곳|장소|시간|시대|배경)\\s*+(?:[\\]>〉》】)）:：,，]|$)|m\\s*+\\d|no\\.?\\s*+\\d"
                    + "|prologue|epilogue|opening|오프닝|서막).*|[(（].*[)）]\\s*+");

    /**
     * 등장인물 소개 자리를 무시로 둔다(풀규칙). 맨 앞 40줄 안의 등장인물 머리줄부터 첫 장면 줄·머리 있는 대사 줄·무대 설명 머리 앞까지다. 소개는
     * 이름 줄과 설명 문단이 섞여 {@link #castSection}이 첫 설명 문단에서 멈추고, 그 뒤 설명이 지문·대사로 읽히던 자리다. 장면·대사가 끝내 없으면
     * 건드리지 않는다.
     */
    private static void castArea(Text text, List<NumberedLine> lines, Map<Integer, Row> rows) {
        int header = -1;
        for (int i = 0, seen = 0; i < text.size() && seen < 40; i++) {
            if (text.blank(i)) continue;
            seen++;
            if (matcher(CAST_TITLE, text.get(i)).matches()) {
                header = i;
                break;
            }
        }
        if (header < 0) return;
        int end = -1;
        for (int j = header + 1; j < text.size(); j++) {
            if (text.blank(j)) continue;
            Row r = rows.get(lines.get(j).no());
            if (r != null && (r.kind() == Kind.SCENE || r.kind() == Kind.DIALOGUE && !r.header().isEmpty())
                    || matcher(SETTING_HEAD, text.get(j)).matches()) {
                end = j;
                break;
            }
        }
        if (end < 0) return;
        for (int j = header; j < end; j++) {
            int no = lines.get(j).no();
            Row r = rows.get(no);
            if (r == null || r.kind() == Kind.DIRECTION || r.kind() == Kind.DIALOGUE) rows.put(no, row(no, Kind.CAST));
        }
    }

    /** 성별·나이를 붙인 인물 설명 줄 — 「윤아 여, 20대 후반, 회사원」「민수 (17세)」「도윤: 남자, 서른」. */
    private static final Pattern CAST_DESC = Pattern.compile(
            "[^\\s,，:：(（]{1,8}+[^\\S\\n]*+[(（:：,，]?+[^\\S\\n]*+(?:(?:남자|여자|남|여)(?=[,，/)）\\s]|$)|\\d{1,2}[^\\S\\n]*+(?:대|세|살)).*");

    /**
     * 머리줄 없는 등장인물 소개를 소개로 둔다(풀규칙). 첫 장면 줄 앞, 맨 앞 80줄 안에서 성별·나이를 붙인 이름 줄({@link #CAST_DESC})이 두 줄 넘게 나오면
     * 그 줄들은 소개다 — 「이름 + 띄어쓰기」 머리로 읽혀 대사가 되던 자리다.
     */
    private static void castDescriptions(Text text, List<NumberedLine> lines, Map<Integer, Row> rows) {
        List<Integer> found = new ArrayList<>();
        for (int i = 0, seen = 0; i < text.size() && seen < 80; i++) {
            if (text.blank(i)) continue;
            seen++;
            Row r = rows.get(lines.get(i).no());
            if (r != null && r.kind() == Kind.SCENE) break;
            if (matcher(CAST_DESC, text.get(i)).matches() && nameLike(CAST_NAME_END.split(text.get(i), 2)[0])) found.add(i);
        }
        if (found.size() < 3) return;
        for (int i : found) rows.put(lines.get(i).no(), row(lines.get(i).no(), Kind.CAST));
    }

    // ── 앞부분 생략 ─────────────────────────────────────

    /** 지은이·옮긴이·연출 같은 만든 사람 낱말(「오세혁 작」「닉 페인 作」「작 / 연출 : …」「‘중렬’ 역」). 짧은 줄에서만 본다. */
    private static final Pattern FRONT_CREDIT = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}])(?:作曲|作詞|作|譯|작|옮김|번역|각색|원작|연출|기획|작곡|작사|편곡|극본|각본|안무|조연출|드라마투르그|written|directed|adapted|translated)"
                    + "(?![\\p{L}\\p{N}])|[’'」』\"”)）][^\\S\\n]*+(?:역|役)(?![\\p{L}\\p{N}])|役");
    /** 공연·극단·학교·오디션 정보(「낙산극회 제 84회 정기공연」「… 2학기 장면제작」「… 오디션 대본_재원役」). 짧은 줄에서만 본다. */
    private static final Pattern FRONT_SHOW = Pattern.compile(
            "(?iu)정기[^\\S\\n]*+공연|공연극|극단|극회|대학교|예술고|전공|학기|오디션|장면[^\\S\\n]*+제작|워크숍|워크샵|쇼케이스|낭독|프로젝트|지정[^\\S\\n]*+대본"
                    + "|제[^\\S\\n]*+\\d{1,4}+[^\\S\\n]*+회|\\d{1,2}+[^\\S\\n]*+차|대본[_\\s]|대본$|공연$|대본집|시나리오_|배우님"
                    + "|^(?:창작[^\\S\\n]*+)?+(?:뮤지컬|연극|낭독극|musical)[^\\S\\n]++|[^\\S\\n](?:역|役|역할)[^\\S\\n]*+$");
    /** 오디션·연습 안내 문장(「대사는 편하게 바꿔도 됩니다」「1일차 대본은 무조건 암기」). */
    private static final Pattern FRONT_GUIDE = Pattern.compile(
            "[^\\n]{0,40}?(?:대사|대본|애드리브|장면)[^\\n]{0,30}?(?:암기|숙지|외워|바꿔도|바꾸셔도|수정해도|자유롭게|편하게|변경[^\\S\\n]*+가능|입에[^\\S\\n]*+붙지)[^\\n]*+");
    /** 작품 정보 항목(「장르: …」「분량: …」「이름 : ___」). */
    private static final Pattern FRONT_META = Pattern.compile(
            "(?iu)[\\[<〈《【(（■□○●◆◇▶▷#*·•\\-\\s]*+(?:장르|분량|러닝[^\\S\\n]*+타임|상영[^\\S\\n]*+시간|공연[^\\S\\n]*+시간|제목|부제|작품명?|이름|성명|날짜|일시|형식|로그라인"
                    + "|키워드|주제|지도[^\\S\\n]*+(?:교수|교사)|학번|학과|촬영[^\\S\\n]*+일정?)[^\\S\\n]*+[\\]>〉》】)）]?+[^\\S\\n]*+[:：].*");
    /** 시놉시스·기획 의도·작품 소개 머리 — 그 밑 문단까지 뺀다. */
    private static final Pattern FRONT_SYNOPSIS = Pattern.compile(
            "(?iu)[\\[<〈《【(（■□○●◆◇▶▷#*·•\\-\\s]*+(?:시놉시스|synopsis|기획[^\\S\\n]*+의도|작품[^\\S\\n]*+(?:소개|설명|의도|개요)|줄거리|이전[^\\S\\n]*+줄거리"
                    + "|지난[^\\S\\n]*+줄거리|작가의[^\\S\\n]*+(?:말|글)|연출의[^\\S\\n]*+(?:말|글)|작가[^\\S\\n]*+의도|작의|로그라인|logline|장르|러닝[^\\S\\n]*+타임|런닝[^\\S\\n]*+타임"
                    + "|(?:의도|주제)(?:[^\\S\\n]*+/[^\\S\\n]*+(?:의도|주제))?+)[^\\S\\n]*+(?:[\\]>〉》】)）:：]|$).*");
    /** 허구 고지(「본 이야기는 허구이며 …」). */
    private static final Pattern FRONT_NOTICE = Pattern.compile("(?:본|이)[^\\S\\n]*+(?:이야기|작품|드라마|영화|대본|내용)(?:은|는)[^\\S\\n]*+(?:허구|실제).*");
    /** 숫자·날짜만 있는 줄(「- 1 -」「2026.10.31 - 11.1」「페이지 1 / 11」). */
    private static final Pattern FRONT_NUMBER = Pattern.compile("(?iu)[\\s\\d.,/\\-–—~:()（）\\[\\]]*+(?:페이지|page|p\\.)?+[\\s\\d.,/\\-–—~:()（）\\[\\]년월일]*+");
    /** 한글 없이 로마자로만 쓴 줄 — 영어 원제·부제·원작자(「THE MAN FROM EARTH」). */
    private static final Pattern FRONT_LATIN = Pattern.compile("[\\p{IsLatin}\\d\\s\\p{Punct}’‘“”–—·:]++");
    private static final Pattern LATIN_WORD = Pattern.compile("\\p{IsLatin}{2}");
    /** 첫 장면 앞 앞부분이 끝나는 줄 — 「상황설명 : …」「상황 …」. */
    private static final Pattern FRONT_STOP = Pattern.compile("[\\[<(（■□○●◆◇▶▷#*·•\\-\\s]*+(?:상황[^\\S\\n]*+설명|상황|장면[^\\S\\n]*+설명|무대[^\\S\\n]*+설명)(?:[^\\S\\n]*+[\\]>)）:：]|$).*");
    /** 앞부분으로 보는 맨 앞 줄 수. */
    private static final int FRONT_MAX = 150;

    /**
     * 첫 대사 앞 앞부분을 대본에서 뺀다(풀규칙). 작가·번역·연출 줄, 공연·극단·학교·오디션 정보, 작품 정보 항목, 시놉시스·기획 의도와 그 문단, 허구 고지,
     * 쪽 번호·날짜 줄, 한글 대본의 로마자 원제 줄이다. 앞부분은 맨 앞에서 첫 장면 줄·무대 설명·「상황설명」·앞부분 모양이 아닌 첫 대사까지다 — 그
     * 뒤는 건드리지 않고, 무대·장면 설명 같은 서술 문장은 남긴다.
     */
    private static void frontMatter(Text text, List<NumberedLine> lines, Map<Integer, Row> rows) {
        boolean hangul = false;
        for (int i = 0, seen = 0; i < text.size() && seen < 40 && !hangul; i++) {
            if (text.blank(i)) continue;
            seen++;
            hangul = text.get(i).codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL);
        }
        boolean synopsis = false;
        int previous = -1;
        for (int i = 0, seen = 0; i < text.size() && seen < FRONT_MAX; i++) {
            int no = lines.get(i).no();
            if (text.blank(i)) continue;
            // 시놉시스 문단은 빈 줄 없이 이어진 줄까지다
            if (previous < 0 || !text.adjacent(previous, i)) synopsis = false;
            previous = i;
            seen++;
            String t = text.get(i);
            Row r = rows.get(no);
            boolean paren = t.startsWith("(") || t.startsWith("（");
            if (r == null || r.kind() == Kind.SCENE || matcher(STAGE, t).matches() || matcher(FRONT_STOP, t).matches()
                    || !paren && matcher(SETTING_HEAD, t).matches()) return;
            // 머리 있는 대사 줄(「도윤: … 오디션 …」)은 작품 정보 항목만 본다
            boolean headed = r.kind() == Kind.DIALOGUE && !r.header().isEmpty();
            if (headed && !matcher(FRONT_META, t).matches()) return;
            boolean shortLine = t.codePointCount(0, t.length()) <= 40 && !matcher(NARRATIVE, t).matches();
            boolean front = matcher(FRONT_META, t).matches() || matcher(FRONT_NOTICE, t).matches() || matcher(FRONT_NUMBER, t).matches()
                    || !headed && t.codePointCount(0, t.length()) <= 80 && matcher(FRONT_GUIDE, t).matches()
                    || !headed && shortLine && (matcher(FRONT_CREDIT, t).find() || matcher(FRONT_SHOW, t).find())
                    || !headed && hangul && matcher(FRONT_LATIN, t).matches() && matcher(LATIN_WORD, t).find();
            if (!headed && matcher(FRONT_SYNOPSIS, t).matches() && t.codePointCount(0, t.length()) <= 30) {
                synopsis = true;
                front = true;
            }
            if (r.kind() == Kind.DIALOGUE && !front && !synopsis) return;
            if (front || synopsis) rows.put(no, row(no, Kind.IGNORE));
        }
    }

    /**
     * 마지막 대사 뒤 끝부분을 대본에서 뺀다(풀규칙). 쌍점 대본이 아닌데 맨 끝 사람이 그 자리 「낱말 : …」 한 줄로 처음 나왔고 그 줄이 말투가 아니면,
     * 그 이름은 배역이 아니라 작품 정보 항목이다 — 그 줄과 그 이름에 이어 붙은 끝 줄을 뺀다. 2026-11-24 운영 대본(띄어쓰기형): 마지막 대사 뒤
     * 「분류 : 인공지능 (AI)」가 배역 「분류」가 되고 그 밑 두 줄이 「분류」 대사로 붙었다.
     */
    private static void backMatter(Text text, List<NumberedLine> lines, Map<Integer, Row> rows, Format format) {
        if (format == Format.COLON) return;
        String name = null;
        int start = -1;
        for (int i = 0; i < text.size(); i++) {
            Row r = rows.get(lines.get(i).no());
            if (r == null || r.kind() != Kind.DIALOGUE || r.speaker().equals(name)) continue;
            name = r.speaker();
            start = i;
        }
        if (name == null || !name.equals(colonName(text.get(start)))) return;
        String t = text.get(start);
        String body = t.substring(t.indexOf(t.contains(":") ? ':' : '：') + 1).strip();
        if (speechEnd(body)) return;
        for (int i = 0; i < start; i++) {
            Row r = rows.get(lines.get(i).no());
            if (r != null && r.kind() == Kind.DIALOGUE && r.speaker().equals(name)) return;
        }
        for (int i = start; i < text.size(); i++) {
            int no = lines.get(i).no();
            Row r = rows.get(no);
            if (r != null && r.kind() == Kind.DIALOGUE) rows.put(no, row(no, Kind.IGNORE));
        }
    }

    // ── 악보 생략 ─────────────────────────────────────

    /** 곡 구조·악기 머리(「Verse 1」「Chorus — 민수」「Main Vocal」). 괄호로 감싼 「[Hook]」은 지문으로 둔다. */
    private static final Pattern SONG_PART = Pattern.compile(
            "(?iu)(?:intro|verse|pre[- ]?+chorus|chorus|bridge|outro|hook|interlude|refrain|coda|main[^\\S\\n]*+vocal|vocal|guitar|bass|drums?+|piano|keyboard)"
                    + "[^\\S\\n]*+\\d{0,2}+[^\\S\\n]*+(?:[-–—:：/][^\\n]{0,24}+)?+");
    /** 코드 진행 줄(「Am F C G」「| C | G/B |」). */
    private static final Pattern CHORDS = Pattern.compile(
            "[\\s|/]*+(?:[A-G][#b♯♭]?+(?:maj|min|m|dim|aug|sus|add)?+\\d{0,2}+(?:/[A-G][#b♯♭]?+)?+[\\s|/]*+){2,}+");
    /** 템포 줄(「♩=120」「BPM 96」). */
    private static final Pattern TEMPO = Pattern.compile("(?iu)[^\\n]*?(?:♩|bpm|tempo[^\\S\\n]*+[:=]?+[^\\S\\n]*+\\d)[^\\n]*+");
    /** 깨진 기호(마디선·OCR 찌꺼기)로 보는 글자. 「_」(빈칸)·「^」(웃음)·「#」(장면)은 넣지 않는다. */
    private static final String BROKEN_MARKS = "|\\@{}=`";

    /**
     * 악보·깨진 기호 줄을 대본에서 뺀다(풀규칙). 곡 구조·악기 머리, 코드 진행, 템포, 기호가 글자보다 많은 줄(한글이 한 자 이하거나 기호가 글자의 1/3을
     * 넘는다)이다. 장면 줄과 머리 있는 대사 줄은 건드리지 않는다 — 배역 이름이 붙은 가사, 이름 줄 밑 가사는 그 배역 대사로 남는다.
     */
    private static void scoreLines(Text text, List<NumberedLine> lines, Map<Integer, Row> rows) {
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i)) continue;
            int no = lines.get(i).no();
            Row r = rows.get(no);
            if (r == null || r.kind() == Kind.IGNORE || r.kind() == Kind.SCENE || r.kind() == Kind.CAST || r.kind() == Kind.TITLE) continue;
            String t = text.get(i);
            boolean headed = r.kind() == Kind.DIALOGUE && !r.header().isEmpty();
            if (matcher(SONG_PART, t).matches() || matcher(CHORDS, t).matches() || matcher(TEMPO, t).matches() || !headed && broken(t)) {
                rows.put(no, row(no, Kind.IGNORE));
            }
        }
    }

    /** 곡 번호 머리(「M01. 제목」「M-3 …」「넘버 2 …」「Song2 …」). */
    private static final Pattern SONG_HEAD = Pattern.compile("(?iu)[\\[<(（#*\\s]*+(?:m[^\\S\\n]*+-?+[^\\S\\n]*+\\d{1,2}+[a-z]?+|넘버[^\\S\\n]*+\\d{1,2}+|song[^\\S\\n]*+\\d{1,2}+)(?![\\d])[^\\n]*+");
    /** 부르는 사람 목록 한 칸(「세훈」「여공 + (백보컬)」「이윤(평)」). */
    private static final Pattern SINGER = Pattern.compile("[^\\S\\n]*+(?:\\p{IsHangul}{1,6}+[0-9A-Z]?+|[A-Z][a-z]{1,10}+)[^\\S\\n]*+(?:[(（][^()（）]{1,8}+[)）])?+[^\\S\\n]*+");
    private static final Pattern SINGER_SPLIT = Pattern.compile("[,，+&/·]");

    /**
     * 곡 번호 머리 바로 밑의 부르는 사람 줄(「- 세훈, 해진」「_실비아, 테드」「여공 + (백보컬)」)을 대본에서 뺀다(풀규칙). 머리 있는 대사가 아니고, 칸마다
     * 짧은 이름이며, 대사에 두 번 넘게 나온 배역이 하나라도 있거나 칸이 둘 이상일 때다. 그 밑 가사는 건드리지 않는다 — 배역 대사로 남는다.
     */
    private static void singerLines(Text text, List<NumberedLine> lines, Map<Integer, Row> rows) {
        Map<String, Integer> speakers = new HashMap<>();
        rows.values().forEach(r -> { if (r.kind() == Kind.DIALOGUE) speakers.merge(r.speaker(), 1, Integer::sum); });
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i) || !matcher(SONG_HEAD, text.get(i)).matches()) continue;
            int j = i + 1;
            while (j < text.size() && text.blank(j)) j++;
            if (j >= text.size() || j - i > 2) continue;
            Row r = rows.get(lines.get(j).no());
            if (r == null || r.kind() != Kind.DIALOGUE && r.kind() != Kind.DIRECTION || r.kind() == Kind.DIALOGUE && !r.header().isEmpty()) continue;
            String t = matcher(LEADING_DASHES, text.get(j)).replaceFirst("");
            if (t.isEmpty() || t.codePointCount(0, t.length()) > 40) continue;
            String[] parts = SINGER_SPLIT.split(t);
            boolean names = true, cast = false;
            for (String part : parts) {
                if (!matcher(SINGER, part).matches()) names = false;
                String bare = matcher(PAREN_PART, part).replaceAll("").strip();
                if (speakers.getOrDefault(bare, 0) >= 2) cast = true;
            }
            if (names && (cast || parts.length >= 2)) rows.put(lines.get(j).no(), row(lines.get(j).no(), Kind.IGNORE));
        }
    }

    /** 기호가 글자보다 많은 줄 — 한글이 한 자 이하이고 로마자가 여섯 자 이하거나, 기호 셋이 글자 수보다 많다. */
    private static boolean broken(String t) {
        int marks = 0, hangul = 0, latin = 0;
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            if (BROKEN_MARKS.indexOf(c) >= 0) marks++;
            else if (c >= '가' && c <= '힣') hangul++;
            else if (c < 128 && Character.isLetter(c)) latin++;
        }
        return marks > 0 && (hangul <= 1 && latin <= 6 || marks * 3 > hangul + latin);
    }

    /** 머리 뒤 둘째 낱말 — 「와이트 히스만 난 …」의 「히스만」. */
    private static final Pattern SECOND_WORD = Pattern.compile("(\\p{IsHangul}{1,4}+)[^\\S\\n]++(?=\\S)");

    /**
     * 띄어 쓴 성·이름(「와이트 히스만」「휴 대커」)을 한 배역으로 잇는다(풀규칙). 띄어쓰기 머리로 받은 첫 낱말 뒤에 같은 낱말이 세 번 이상, 그 이름
     * 머리 줄의 80% 이상에서 오면 그 낱말까지가 이름이다. 둘째 낱말이 조사·어미로 끝나면(「민수 오늘은」) 말이라 잇지 않는다. 첫 낱말만 이름으로 받아 둘째 낱말이 대사 첫머리에 남던 자리다.
     */
    private static void fullNames(Map<Integer, Row> rows, Text text, List<NumberedLine> lines) {
        Map<String, Integer> heads = new HashMap<>();
        Map<String, Map<String, Integer>> seconds = new HashMap<>();
        Map<Integer, Integer> index = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) index.put(lines.get(i).no(), i);
        for (Row row : rows.values()) {
            if (row.kind() != Kind.DIALOGUE || row.header().isEmpty() || row.speaker().indexOf(' ') >= 0) continue;
            String t = text.get(index.get(row.no()));
            if (!t.startsWith(row.speaker()) || t.length() <= row.speaker().length() || !Character.isWhitespace(t.charAt(row.speaker().length()))) continue;
            heads.merge(row.speaker(), 1, Integer::sum);
            Matcher gap = matcher(SPACE_AFTER, t).region(row.speaker().length(), t.length());
            Matcher m = matcher(SECOND_WORD, t);
            if (gap.lookingAt() && m.region(gap.end(), t.length()).lookingAt()) {
                seconds.computeIfAbsent(row.speaker(), key -> new HashMap<>()).merge(m.group(1), 1, Integer::sum);
            }
        }
        Map<String, String> renamed = new HashMap<>();
        seconds.forEach((name, words) -> words.forEach((word, n) -> {
            if (n >= 3 && n * 10 >= heads.get(name) * 8 && hangulName(word) && !speechEnd(word)) renamed.put(name, name + " " + word);
        }));
        if (renamed.isEmpty()) return;
        rows.replaceAll((no, row) -> {
            String full = row.kind() == Kind.DIALOGUE ? renamed.get(row.speaker()) : null;
            if (full == null) return row;
            String t = text.get(index.get(no));
            String header = row.header();
            if (!header.isEmpty() && t.startsWith(full)) {
                Matcher gap = matcher(SPACE_AFTER, t).region(full.length(), t.length());
                header = gap.lookingAt() ? t.substring(0, gap.end()) : full;
            }
            return new Row(no, Kind.DIALOGUE, full, header);
        });
    }

    // ── PDF 줄 잇기 ────────────────────────────────────

    /**
     * PDF 에서 화면 폭에 맞춰 잘린 줄을 잇는다(풀규칙, PDF 원본). PDF 는 그려진 줄 그대로 뽑혀 문장 중간에서 끊기고, 끊긴 줄 첫 글자(「고」「게」)가
     * 배역 이름처럼 보였다(2026-11-21 희곡 재생). 폭은 글 있는 줄 길이의 90번째 값이고, 그 80% 이상으로 꽉 찬 줄이 문장 끝 부호 없이 끝나면 다음 줄을
     * 잇는다 — 다음 줄이 배역 머리·괄호·장면·쪽 번호·「무대 …」로 시작하면 잇지 않는다. 끊긴 자리 끝에 공백이 남아 있으면 띄어 잇고(PDFBox 는
     * 원래 띄어쓰기 자리에서 끊긴 줄 끝에 공백을 남긴다), 없으면 붙여 잇는다(낱말 중간에서 끊김). 이은 줄은 첫 줄 번호를 쓴다.
     */
    /** 폭에서 끊긴 자리가 글 줄의 이만큼(%) 이상이어야 잇는다 — 짧은 줄로 쓴 보통 대본을 건드리지 않으려는 것이다. */
    static final int UNWRAP_MIN_CUT_PERCENT = 5;

    public static List<NumberedLine> unwrap(List<NumberedLine> lines) {
        List<Integer> lengths = new ArrayList<>();
        for (NumberedLine line : lines) {
            String c = clean(line.text());
            if (!c.isEmpty()) lengths.add(c.codePointCount(0, c.length()));
        }
        if (lengths.size() < 20) return lines;
        java.util.Collections.sort(lengths);
        int width = lengths.get((int) (lengths.size() * 0.9));
        if (width < 20) return lines;
        // 끊김이 보일 때만 잇는다 — 폭까지 찬 줄이 끝 부호 없이 바로 다음 줄로 이어지는 자리가 글 줄의 5% 이상. 붙여넣기·한글·워드 원문도
        // PDF 를 복사해 끊긴 글이 많아 파일 종류로 가르지 않는다(2026-11-23 운영 대본: 문턱 없이 457편·5% 문턱 356편을 이어 일치는 같고,
        // 10% 문턱은 0.1%p 낮았다)
        int cuts = 0;
        for (int i = 0; i + 1 < lines.size(); i++) {
            if (lines.get(i + 1).no() == lines.get(i).no() + 1 && !clean(lines.get(i + 1).text()).isEmpty() && cutAtWidth(lines.get(i).text(), width)) cuts++;
        }
        if (cuts * 100 < lengths.size() * UNWRAP_MIN_CUT_PERCENT) return lines;
        return unwrap(lines, width, new HashSet<>(full(lines, true, true).roster()));
    }

    static List<NumberedLine> unwrap(List<NumberedLine> lines, int width, Set<String> names) {
        List<NumberedLine> out = new ArrayList<>();
        StringBuilder text = null;
        int first = -1;
        String lastRaw = null;
        int lastNo = Integer.MIN_VALUE;
        for (NumberedLine line : lines) {
            String c = clean(line.text());
            boolean join = text != null && !c.isEmpty() && line.no() == lastNo + 1 && cutAtWidth(lastRaw, width) && !startsTurn(c, names);
            if (join) {
                String joined = text.toString().stripTrailing();
                text.setLength(0);
                text.append(joined).append(endsWithSpace(lastRaw) ? " " : "").append(c);
            } else {
                if (text != null) out.add(new NumberedLine(first, text.toString()));
                text = new StringBuilder(line.text());
                first = line.no();
            }
            lastRaw = line.text();
            lastNo = line.no();
        }
        if (text != null) out.add(new NumberedLine(first, text.toString()));
        return out;
    }

    /** 폭 끝까지 찬 줄이 문장 끝 부호 없이 끝났나 — 화면 폭에서 잘린 줄. */
    private static boolean cutAtWidth(String raw, int width) {
        String c = clean(raw);
        return c.codePointCount(0, c.length()) * 10 >= width * 8 && !matcher(TERMINAL, c).matches();
    }

    /** 줄 끝(보이지 않는 글자를 빼고)에 공백이 남았나. */
    private static boolean endsWithSpace(String raw) {
        String s = matcher(INVISIBLE, raw).replaceAll("");
        return !s.isEmpty() && Character.isWhitespace(s.charAt(s.length() - 1));
    }

    /** 새 차례로 시작하는 줄인가 — 배역 머리·이름 줄·괄호·장면·쪽 번호·「무대 …」. */
    private static boolean startsTurn(String c, Set<String> names) {
        if (c.startsWith("(") || c.startsWith("（") || c.startsWith("[") || scene(c) || matcher(PAGE, c).matches() || matcher(STAGE, c).matches()) {
            return true;
        }
        String alone = standaloneName(c);
        return head(c, names) != null || alone != null && names.contains(alone);
    }

    /** 무시할 줄 — 꾸밈 선(「⸻」「*****」), 마크다운 메모(「* **메모:** …」), 음악 그림 글자로 시작하는 줄(「🎼 …」). */
    private static final Pattern IGNORABLE = Pattern.compile(
            "[-–—―─━═=*~_·•■□◆◇○●◎⸺⸻]{3,}+|⸻++|[*\\-•][^\\S\\n]*+\\*\\*.*|[\\x{1F3B5}\\x{1F3B6}\\x{1F3BC}].*");
    /** 독백 제목 — 「햄릿 독백」「오필리어의 독백」 / 「[독백] 서진」「독백: 서진」. */
    private static final Pattern TITLE_BEFORE = Pattern.compile("([\\p{IsHangul}A-Za-z]{1,8}?)(?:의)?[^\\S\\n]*+독백");
    private static final Pattern TITLE_AFTER = Pattern.compile("독백[^\\S\\n]*+[\\])】:：\\-–—]*+[^\\S\\n]*+([\\p{IsHangul}A-Za-z]{1,8})[^\\S\\n]*+");

    /** 첫 줄 「작품_이름(설명)」「작품 - 이름(20대)」 — 독백 대본 머리. 이름은 구분 부호 뒤, 괄호 앞. */
    private static final Pattern TITLE_NAME_LINE = Pattern.compile(
            "[^\\n]{1,30}?[_\\-–—·][^\\S\\n]*+([\\p{IsHangul}A-Za-z]{1,8})[^\\S\\n]*+[(（][^)）\\n]{1,20}+[)）][^\\S\\n]*+");
    /** 대괄호 안 이름만 있는 줄 — 「[민수]」. */
    private static final Pattern BRACKET_NAME_LINE = Pattern.compile("\\[[^\\S\\n]*+([^\\]\\n]{1,14}?)[^\\S\\n]*+]");

    /** 이름 바로 뒤 괄호에 쉼표가 이어진 나머지 — 「(유진), 양복 재킷을 …」. */
    private static final Pattern PAREN_COMMA = Pattern.compile("[(（][^()（）]{1,10}+[)）][^\\S\\n]*+[,，].*");
    /** 무대 신호 낱말만 있는 글 — 「등장.」「긴 침묵」. */
    private static final Pattern CUE_ONLY = Pattern.compile("(?:(?:긴|짧은|잠시|다시)[^\\S\\n]++)?+(?:등장|퇴장|입장|암전|사이|정적|침묵)[^\\S\\n]*+[.…]*+");
    /** 연출 지시 머리 — 「화면: …」「[자막]: …」「음악 : …」「배경: …」「장소: …」. */
    private static final Pattern SCREEN_HEAD = Pattern.compile("[\\[(]?+[^\\S\\n]*+(?:화면|자막|음악|음향|효과음|효과|배경|장소|시간|무대)[^\\S\\n]*+[\\])]?+[^\\S\\n]*+[:：]");
    /** 짧은 무대 신호로 끝나는 줄 — 「사이.」「긴 침묵」「암전.」「연수 등장.」. 30자 안의 앞말만 허용한다. */
    private static final Pattern CUE = Pattern.compile("[^\\n]{0,30}?(?:등장|퇴장|입장|암전|사이|정적|침묵)[^\\S\\n]*+[.…]*+");
    /** 확실한 대사 말끝 — 이름에는 오지 않는다. */
    private static final Pattern SURE_SPEECH_END = Pattern.compile(".*(?:요|니다|까|죠|네|래|세요|군요|구나|거든|잖아|는데|라고)[.!?…~]*");
    /** 블록 이름 줄로 받지 않는 조사 끝(「법정에」「무대에는」「허공에다가」). 「하은」「지은」처럼 이름에 흔한 끝은 둔다. */
    private static final Pattern PLACE_PARTICLE = Pattern.compile(".*(?:에|에서|에게|에다가|에는|으로|로는|한테|처럼|의|까지|부터)");

    /** 글자마다 띄운 이름 — 「칠    수」「에 밀 리」. */
    private static final Pattern LETTER_SPACED = Pattern.compile("\\S(?:[^\\S\\n]++\\S)++");
    /** 문장이나 줄이 끝난 모양 — 끝이 마침표·물음표·느낌표·말줄임·물결·닫는 괄호·따옴표. */
    private static final Pattern TERMINAL = Pattern.compile(".*[.?!…~」』”\"')）\\]]");

    /** 흔한 한국 성씨 — 「김민수」의 「김」. 두 글자 성은 {@link #COMPOUND_SURNAMES}. 역할 이름 앞 글자로 흔한 「부」(부반장)는 뺐다. */
    private static final Set<String> SURNAMES = Set.copyOf(List.of(("김 이 박 최 정 강 조 윤 장 임 한 오 서 신 권 황 안 송 류 유 전 홍 고 문 양 손"
            + " 배 백 허 남 심 노 하 곽 성 차 주 우 구 민 진 나 지 엄 채 원 천 방 공 현 함 변 염 여 추 도 소 석 선 설 마 길 연 위 표 명 기 반 왕"
            + " 금 옥 육 인 맹 제 모 탁 국 어 은 편 용 예 경 봉").split(" ")));
    /** 성 뒤에 와도 사람 이름이 아니라 역할인 말 — 「여학생」·「학생」, 「전남편」·「남편」은 다른 사람이거나 묶을 근거가 없다. */
    private static final Set<String> ROLE_WORDS = Set.of("학생", "남편", "아내", "원장", "반장", "대장", "주인", "부인", "사장", "회장", "선생",
            "선생님", "형사", "의사", "기자", "직원", "손님", "경찰", "간호사", "교수", "교사", "군인", "병사", "장교", "소녀", "소년", "여자", "남자",
            "아이", "아저씨", "아줌마", "할머니", "할아버지", "엄마", "아빠", "어머니", "아버지", "언니", "오빠", "누나", "동생", "친구", "사람", "청년",
            "노인", "부장", "과장", "대리", "실장", "팀장", "국장", "비서", "기사", "배우", "감독", "작가", "가수", "점원", "사원", "신입", "주임",
            "이장", "마님", "도령", "공주", "왕자", "대감", "영감", "상궁", "내관", "판사", "검사", "변호사", "목사", "신부", "수녀", "스님", "의원",
            "시장", "소장", "차장", "부대장", "중대장", "소대장");
    private static final Set<String> COMPOUND_SURNAMES = Set.of("남궁", "제갈", "선우", "황보", "독고", "사공", "서문", "동방", "어금", "망절");

    /**
     * 성 + 이름(「김민수」「김 민수」)과 이름만(「민수」「민 수」)으로 갈린 같은 사람을 하나로 묶는다(풀규칙). 이름 2~3글자만 본다. 같은 이름에
     * 성이 둘 이상 붙어 있으면(「김민수」·「이민수」) 누가 누군지 몰라 묶지 않고, 성 뒤가 역할 낱말이면(「여학생」·「학생」) 묶지 않는다.
     * 「민수 엄마」처럼 뒤에 말이 붙은 이름은 성 조합이 아니라 그대로다. 남기는 표기는 조립의 같은 사람 묶기와 같이 대사가 많은 쪽, 같으면 짧은 쪽,
     * 그다음 먼저 나온 쪽이다 — 2026-11-19 운영 대본에서 AI가 하나로 둔 126쌍 중 99쌍이 이름만 쪽을 남겼다.
     *
     * @param speakers 대사 줄마다의 화자(같은 이름이 여러 번 — 대사 수를 센다)
     * @return 바꿀 화자 표기 → 남길 화자 표기
     */
    public static Map<String, String> surnameMerges(List<String> speakers) {
        Map<String, Integer> count = new LinkedHashMap<>();
        speakers.forEach(speaker -> count.merge(speaker, 1, Integer::sum));
        Map<String, List<String>> bySquash = new LinkedHashMap<>();
        for (String speaker : count.keySet()) {
            bySquash.computeIfAbsent(CharacterNames.squash(speaker), key -> new ArrayList<>()).add(speaker);
        }
        Map<String, List<String>> fullsByGiven = new HashMap<>();
        for (String squashed : bySquash.keySet()) {
            for (String surname : List.of(squashed.length() > 2 ? squashed.substring(0, 2) : "", squashed.substring(0, Math.min(1, squashed.length())))) {
                if (surname.isEmpty() || !(SURNAMES.contains(surname) || COMPOUND_SURNAMES.contains(surname))) continue;
                String given = squashed.substring(surname.length());
                if (matcher(GIVEN_NAME, given).matches() && !ROLE_WORDS.contains(given) && bySquash.containsKey(given)) {
                    fullsByGiven.computeIfAbsent(given, key -> new ArrayList<>()).add(squashed);
                    break;
                }
            }
        }
        List<String> order = new ArrayList<>(count.keySet());
        Map<String, String> merged = new HashMap<>();
        fullsByGiven.forEach((given, fulls) -> {
            if (fulls.size() != 1) return;
            List<String> group = new ArrayList<>(bySquash.get(fulls.getFirst()));
            group.addAll(bySquash.get(given));
            String kept = java.util.Collections.min(group, java.util.Comparator.comparing((String name) -> -count.get(name))
                    .thenComparing(name -> name.codePointCount(0, name.length())).thenComparing(order::indexOf));
            group.stream().filter(name -> !name.equals(kept)).forEach(name -> merged.put(name, kept));
        });
        return merged;
    }

    /** 비운 줄 앞의 이름 같은 낱말 — 쌍점·대괄호 머리, 또는 조사로 끝나지 않는 한글 2~5자 첫 낱말. */
    private static String leadingName(String t) {
        String name = colonName(t);
        if (name != null) return name;
        // 번호·기호가 붙은 이름: 「남자 2」「여자1」「학생A」, 또는 「A」「B」 한 글자
        Matcher labeled = matcher(LABELED_HEAD, t);
        if (labeled.lookingAt()) return labeled.group(1);
        name = group(BRACKET_HEAD, t);
        if (name != null && nameLike(name.strip())) return name.strip();
        name = markName(t);
        if (name != null) return name;
        Matcher number = matcher(NUMBER_HEAD, t);
        if (number.lookingAt()) return number.group(1);
        name = group(SPACE_HEAD, t);
        // 줄 앞 첫 낱말은 띄어쓰기 이름 모양일 때만(횟수 기준은 부르는 쪽) — PDF 에서 잘린 줄의 「고」「게」, 흔한 말 「잠시」「그런」이
        // 배역이 됐다(2026-11-21 희곡 재생)
        return name != null && spaceName(name, Integer.MAX_VALUE) ? name : null;
    }

    /**
     * 풀규칙의 서술 판정 — {@link #narrative}에 더해 현재형 서술(받침 ㄴ·「는」 + 다: 「잠근다」「들어온다」「웃는다」)과 「있다·없다」로
     * 끝나는 줄. 대사 말투 끝이면 아니다. 하이브리드({@link #of})는 쓰지 않는다.
     */
    /** 사람을 주어로 세운 줄 머리 — 「민수, …」「민수는 …」「민수가 …」. */
    private static final Pattern SUBJECT_HEAD = Pattern.compile("(\\p{IsHangul}{1,6}?)(?:[,，]|[은는이가][^\\S\\n])");
    /** 줄 안 문장 끝 — 「…튼다.」의 「튼다」. */
    private static final Pattern INNER_END = Pattern.compile("(?<!\\p{IsHangul})(\\p{IsHangul}{0,7}다)[.。](?=[\\s\"”’']|$)");
    private static final Pattern PAREN_PART = Pattern.compile("[(（][^()（）]*+[)）]");

    /**
     * 말하는 사람이나 듣는 사람을 가리키는 낱말 — 「나는 너를 사랑한다.」「우린 그런 사이.」. 지문은 사람을 이름으로 부르므로 이 낱말이 따로
     * 서 있으면 평서체로 끝나도 대사다. 다른 뜻으로 흔한 「저」(저 문)·「전」(전에)·「내」(극장 내)·「날」·「네」는 넣지 않는다.
     */
    private static final Pattern ADDRESS = Pattern.compile("(?<!\\p{IsHangul})(?:나(?:는|도|를|의|한테|에게|랑|만)?|난|내가|내게|너(?:는|도|를|의|한테|에게|랑|만)?|넌|널"
            + "|네가|니가|너희(?:는|가|도|를|들)?|우리(?:는|가|도|를|의|한테|에게|끼리)?|우린|우릴|저는|저도|저를|제가|저희(?:는|가|도|를)?"
            + "|당신(?:은|이|도|을|의|한테|에게)?|자네(?:는|가|도|를)?|그대(?:는|가|를)?)(?!\\p{IsHangul})");
    /** 따옴표로 묶은 말 — 지문 안에 옮긴 말이라 그 안의 「나」는 이 줄이 대사라는 근거가 아니다. */
    private static final Pattern QUOTED_PART = Pattern.compile("[\"“][^\"“”\\n]*+[\"”]|[‘'][^‘’'\\n]*+[’']");

    /** 괄호와 따옴표 밖에 {@link #ADDRESS} 낱말이 있는가. */
    private static boolean addressed(String t) {
        return matcher(ADDRESS, matcher(QUOTED_PART, matcher(PAREN_PART, t).replaceAll(" ")).replaceAll(" ")).find();
    }

    /**
     * 풀규칙의 지문 판정 — {@link #told}에 더해, 사람을 주어로 세우고(「민수, …」「민수는 …」) 괄호 밖 문장이 서술로 닫히는 줄(「민수, 창문을 연다.
     * 바람이」). 지문 문단이 화면 폭에서 잘려 줄 끝이 문장 중간이면 줄 끝만 보는 {@link #told}가 놓쳐 앞 사람 대사로 붙던 자리다. 대명사(「나는 간다.」)는
     * 주어로 보지 않는다.
     */
    private static boolean toldLine(String t) {
        if (addressed(t)) return false;
        if (told(t)) return true;
        Matcher subject = matcher(SUBJECT_HEAD, t);
        if (!subject.lookingAt() || NOT_NAMES.contains(subject.group(1)) || NOT_NAMES.contains(t.substring(0, subject.end()).strip())) return false;
        Matcher end = matcher(INNER_END, matcher(PAREN_PART, t).replaceAll(""));
        while (end.find()) {
            if (told(end.group(1))) return true;
        }
        return false;
    }

    /** 문장 끝의 빈칸·마침표·닫는 따옴표와 괄호. */
    private static final Pattern SENTENCE_TAIL = Pattern.compile("[\\s.。…\"”’')）]++$");

    /**
     * 이름 머리 뒤 나머지가 서술 지문인가(SOMA-1434) — 마침표로 끝나고, 물음·느낌표가 없고, 문장마다 서술로 닫히고({@link #told}), 쉼표로 끊은
     * 마디에 대사 말투 끝(「대단하네, 야, …」)이 없다. 「~란다」「~단다」「~냔다」는 받침 ㄴ + 다라도 말투다(「의사란다.」「없단다.」). 마침표 없는
     * 「…서로를 비춘다」는 노랫말일 수 있다. 운영 대본 대조에서 이런 대사가 지문이 됐다.
     */
    private static boolean toldRest(String rest) {
        String closed = rest.strip();
        if (!(closed.endsWith(".") || closed.endsWith("。")) || rest.indexOf('?') >= 0 || rest.indexOf('!') >= 0) return false;
        for (String sentence : rest.split("(?<=[.。…])\\s+")) {
            String bare = matcher(SENTENCE_TAIL, sentence).replaceFirst("");
            if (bare.endsWith("란다") || bare.endsWith("단다") || bare.endsWith("냔다") || !told(sentence)) return false;
            for (String clause : bare.split("[,，]")) {
                if (speechEnd(clause.strip())) return false;
            }
        }
        return true;
    }

    private static boolean told(String t) {
        if (addressed(t)) return false;
        if (narrative(t)) return true;
        if (speechEnd(t)) return false;
        int stop = t.length();
        // 공백은 정규식 \\s 와 같은 ASCII 공백만 — 끝의 공백·마침표·말줄임·따옴표·닫는 괄호를 걷는다
        while (stop > 0 && " \t\n\u000B\f\r.。…\"”’')）".indexOf(t.charAt(stop - 1)) >= 0) stop--;
        String bare = t.substring(0, stop);
        if (bare.length() < 2 || !bare.endsWith("다")) return false;
        char before = bare.charAt(bare.length() - 2);
        boolean finalN = before >= 0xAC00 && before <= 0xD7A3 && (before - 0xAC00) % 28 == 4;
        return finalN || before == '는' || bare.endsWith("있다") || bare.endsWith("없다");
    }

    /**
     * 쌍점 대신 붙임표·쌍반점·닫는 괄호로 나눈 머리 — 「병사- 거기 서라!」「현우; 해인아!」「여)나 갈게」. 이름에 바로 붙어야 하고 뒤에 글이 있어야 한다.
     * 「(웃으며)」처럼 여는 괄호가 앞에 있으면 아니다.
     */
    private static final Pattern MARK_HEAD = Pattern.compile("([^\\s\\-–;；()（）:：\\[\\]]{1,8}+)[\\-–;；)）][^\\S\\n]*+(?=[^\\s\\-–;；)）\\d])");

    /**
     * 구분 부호 머리 — 「혜정 - 살려줘」「태하/ 그럼」「장영철) 안녕」「1 : 너」. 줄 앞 낱말(앞 붙임표 허용) 뒤에 부호 하나가 오고 뒤에 글이
     * 있다. 빗금은 뒤가 띄어졌을 때만이다 — 「크리스/케이트」는 두 배우가 나눠 맡는 한 배역이다. 부호마다 서로 다른 이름이 되풀이될 때만
     * 받는다({@link #full}).
     */
    private static final Pattern SEP_HEAD = Pattern.compile(
            "(?:[-–—][^\\S\\n]*+)?+([^\\s\\-–—/／)）:：;；(（\\[\\]]{1,8}+)[^\\S\\n]*+([-–—)）:：;；]|[/／](?=[^\\S\\n]))[^\\S\\n]*+(?=[^\\s\\-–—/／)）:：;；])");
    /** 이름과 쌍점만 있는 줄 — 「여자:」. */
    private static final Pattern COLON_LINE = Pattern.compile("([^:：]{1,12}+)[:：]");

    /** 구분 부호 머리의 이름으로 볼 낱말 — 한글이 든 이름이나 로마자 두 글자 넘는 이름(「C/G」 같은 코드는 아니다), 쌍점·닫는 괄호 앞의 숫자 1~2자리. */
    private static boolean sepName(String name, String mark) {
        if (matcher(SHORT_NUMBER, name).matches()) return ":：)）".contains(mark);
        if (!nameLike(name) || matcher(CREDIT, name).matches()) return false;
        // 한글 이름은 끝 글자를 묻지 않는다(「동은」「지은」) — 같은 부호 뒤 되풀이가 거른다
        if (name.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL)) return true;
        return matcher(LATIN_NAME, name).matches();
    }

    private static String markName(String t) {
        String name = group(MARK_HEAD, t);
        return name != null && nameLike(name) ? name : null;
    }

    /** 숫자만 쓴 배역 머리 — 「4 야. 너희들 …」. 뒤에 글자가 와야 한다(「6 장」「1 막」은 장면이라 먼저 걸러진다). */
    private static final Pattern NUMBER_HEAD = Pattern.compile("(\\d{1,2})[^\\S\\n]++(?=[\\p{L}(（])");

    /** 번호·기호가 붙은 이름 머리 — 「남자 2 …」「여자1 …」「학생A …」「A …」. */
    private static final Pattern LABELED_HEAD = Pattern.compile("(\\p{IsHangul}{1,4} ?[0-9A-Z]{1,2}|[A-Z])\\s+(?=\\S)");
    /** 숫자 번호 배역 — 「참가자 9」「남자1」의 앞말과 번호. */
    private static final Pattern NUMBERED_ROLE = Pattern.compile("(\\p{IsHangul}{1,4}) ?(\\d{1,2})");

    /** 이름 뒤 두 칸 이상·탭 머리 — 「수아  …」「도냐 아순시온  …」「참가자 9  …」(두 낱말까지). */
    private static final Pattern WIDE_GAP_HEAD = Pattern.compile("(\\S{1,8}(?: \\S{1,8})?)(\\s++)");

    /**
     * 대본의 머리 모양 — 줄마다 원문 들여쓰기 칸 수와 머리 낱말(넓은 칸 앞 두 낱말까지, 아니면 번호 머리나 첫 낱말), 그리고 대본을 지배하는
     * 「넓은 칸 머리」의 들여쓰기. {@code indent} 가 -1 이면 지배하는 모양이 없다.
     */
    private record HeadShape(int[] indents, String[] heads, int indent) {
        /**
         * 이 줄의 첫 낱말 {@code name} 을 이름 후보로 셀까 — 지배하는 모양이 없으면 그대로 센다. 있으면 그 들여쓰기 줄에서, 그 줄 머리 낱말이거나 두 낱말
         * 이름(「도냐 아순시온」)의 앞 낱말일 때만 센다. 번호 머리(「참가자 13 …」)의 앞말 「참가자」는 세지 않는다. 같은 들여쓰기의 한 칸 머리(「관리인
         * 저..」)는 센다 — 넓은 칸 대본의 한 칸 조연이 사라졌다(2026-11-24 운영 대본 대조).
         */
        boolean fits(int i, String name) {
            if (indent < 0) return true;
            String head = heads[i];
            return indents[i] == indent && head != null
                    && (head.equals(name) || head.startsWith(name + " ") && !matcher(NUMBERED_ROLE, head).matches());
        }

        /** 지배하는 모양이 있고 이 줄이 그 들여쓰기인가. */
        boolean indentFits(int i) {
            return indent >= 0 && indents[i] == indent;
        }
    }

    /**
     * 대본의 머리 모양을 잰다. 머리 낱말 뒤가 두 칸 이상인 이름 같은 줄을 들여쓰기별로 세어, 가장 많은 들여쓰기가 여섯 줄 이상이고, 그 모양으로 두 번
     * 넘게 나온 이름이 둘 이상이고, 같은 들여쓰기의 한 칸 머리보다 두 배 이상 많을 때만 지배하는 모양이다. 한 칸 머리(「민수 안녕」)로 쓴 대본은 넓은
     * 칸이 드물어 켜지지 않는다. 2026-11-24 운영 대본: 대사는 「·민지··저 아직 …」(한 칸 들여 이름 뒤 두 칸)인데 대사가 이어지는 줄(「···빨리 이
     * 모든 게 …」)과 지문(「쓰러진 참가자 9의 …」)의 첫 낱말이 횟수만으로 배역 「빨리」「쓰러진」이 됐다. 번호 배역 머리(「·참가자 3 …」)는 한 칸
     * 머리로 세지 않는다 — 번호 배역이 많은 짧은 대본에서 넓은 칸 10줄이 번호 머리 6줄에 밀려 모양이 꺼졌다(2026-11-24 합성 대본).
     */
    private static HeadShape headShape(Text text, List<NumberedLine> lines) {
        int[] indents = new int[text.size()];
        String[] heads = new String[text.size()];
        Map<Integer, Integer> wideLines = new HashMap<>();
        Map<Integer, Integer> narrowLines = new HashMap<>();
        Map<Integer, Map<String, Integer>> wideNames = new HashMap<>();
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i)) continue;
            String raw = lines.get(i).text();
            int indent = 0;
            for (int k = 0; k < raw.length(); k++) {
                char c = raw.charAt(k);
                if (matcher(INVISIBLE, String.valueOf(c)).matches()) continue;
                if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) break;
                indent++;
            }
            indents[i] = indent;
            String t = text.get(i);
            Matcher m = matcher(WIDE_GAP_HEAD, t);
            boolean wide = m.lookingAt() && (m.group(2).length() >= 2 || m.group(2).indexOf('\t') >= 0);
            if (!wide) {
                m = matcher(LABELED_HEAD, t);
                if (!m.lookingAt()) m = matcher(SPACE_HEAD, t);
                if (!m.lookingAt()) continue;
            }
            if (!nameLike(m.group(1))) continue;
            heads[i] = m.group(1);
            // 번호 배역(「참가자 3 …」)은 번호가 구분이라 한 칸이어도 넓은 칸 대본의 머리다 — 한 칸 머리로 세지 않는다
            if (!wide && matcher(NUMBERED_ROLE, m.group(1)).matches()) continue;
            (wide ? wideLines : narrowLines).merge(indent, 1, Integer::sum);
            if (wide) wideNames.computeIfAbsent(indent, key -> new HashMap<>()).merge(m.group(1), 1, Integer::sum);
        }
        int indent = wideLines.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
        if (indent < 0) return new HeadShape(indents, heads, -1);
        int count = wideLines.get(indent);
        long repeated = wideNames.get(indent).values().stream().filter(n -> n >= 2).count();
        boolean dominant = count >= 6 && repeated >= 2 && count >= 2 * narrowLines.getOrDefault(indent, 0);
        return new HeadShape(indents, heads, dominant ? indent : -1);
    }

    /**
     * 번호 배역 가족: 받은 번호 배역(「참가자 9」「참가자 10」)이 둘 이상인 대본은 번호로 배역을 나누는 대본이다 — 번호 머리가 한 번만 나와도
     * 같은 앞말의 번호가 이미 받은 배역이거나, 그 줄이 대본의 머리 모양 들여쓰기에 있으면 배역으로 받는다. 번호 배역이 하나뿐인 대본은 우연한
     * 「낱말 + 숫자」(「사과 3 개」)일 수 있어 켜지 않는다. 2026-11-24 운영 대본: 한 번 나온 「참가자 7」「참가자 11」이 앞말 「참가자」 대사가
     * 되고, 한 번씩 나온 「진행요원 1」「진행요원 2」는 「진행요원」이 됐다.
     */
    private static void numberedFamily(Map<String, Integer> labeled, Set<String> atHead, Set<String> names) {
        Set<String> prefixes = new HashSet<>();
        int members = 0;
        for (String name : names) {
            Matcher m = matcher(NUMBERED_ROLE, name);
            if (m.matches()) {
                prefixes.add(m.group(1));
                members++;
            }
        }
        if (members < 2) return;
        labeled.forEach((name, n) -> {
            Matcher m = matcher(NUMBERED_ROLE, name);
            if (m.matches() && !matcher(CREDIT, name).matches() && (prefixes.contains(m.group(1)) || atHead.contains(name))) names.add(name);
        });
    }

    /** 이름을 못 찾은 글이 산문인가 — 글 있는 줄의 60% 이상이 서술로 닫힌다. */
    private static boolean proseLike(Text text) {
        int content = 0;
        int told = 0;
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i)) continue;
            content++;
            if (directionLike(text.get(i))) told++;
        }
        return content > 0 && told * 10 >= content * 6;
    }

    // ── 원문 ───────────────────────────────────────────

    /** 판단용 글과 빈 줄·이웃 판정. 빈 줄 = 원문 빈 줄(번호가 건너뜀)이나 보이지 않는 글자만 있는 줄. */
    private static final class Text {
        private final List<NumberedLine> lines;
        private final List<String> text;

        Text(List<NumberedLine> lines) {
            this.lines = lines;
            this.text = new ArrayList<>(lines.size());
            for (NumberedLine line : lines) {
                text.add(clean(line.text()));
            }
        }

        int size() { return text.size(); }

        String get(int i) { return text.get(i); }

        boolean blank(int i) { return text.get(i).isEmpty(); }

        /** {@code a} 바로 다음 줄이 {@code b} 이고 둘 다 글이 있는가(사이에 빈 줄 없음). */
        boolean adjacent(int a, int b) {
            return b == a + 1 && b < text.size() && lines.get(b).no() == lines.get(a).no() + 1 && !blank(a) && !blank(b);
        }

        int firstContent() {
            for (int i = 0; i < text.size(); i++) {
                if (!blank(i)) return i;
            }
            return -1;
        }

        int contentCount() {
            int n = 0;
            for (int i = 0; i < text.size(); i++) {
                if (!blank(i)) n++;
            }
            return n;
        }
    }

    // ── 등장인물 소개 ─────────────────────────────────────

    private static Set<Integer> castSection(Text text, Set<String> names) {
        Set<Integer> cast = new LinkedHashSet<>();
        for (int i = 0; i < Math.min(text.size(), 40); i++) {
            if (text.blank(i)) continue;
            Matcher header = matcher(CAST_HEADER, text.get(i));
            if (!header.matches()) continue;
            cast.add(i);
            String inline = header.group(1);
            if (inline != null && !inline.isBlank()) {
                for (String name : INLINE_NAMES.split(inline)) {
                    String n = name.strip();
                    if (nameLike(n)) names.add(n);
                }
                return cast;
            }
            // 소개 묶음은 빈 줄에서 끝난다(머리줄 바로 뒤의 빈 줄은 건너뛴다)
            int j = i + 1;
            while (j < text.size() && text.blank(j)) j++;
            for (int last = -1; j < text.size(); j++) {
                if (last >= 0 && !text.adjacent(last, j)) break;
                String t = text.get(j);
                Matcher line = matcher(CAST_LINE, t);
                String name = line.matches() ? line.group(1).strip() : standaloneName(t);
                if (name == null || !nameLike(name)) break;
                names.add(name);
                cast.add(j);
                last = j;
            }
            return cast;
        }
        return cast;
    }

    // ── 머리 ───────────────────────────────────────────

    private record Head(String name, String header, Format format) {
    }

    private static Head head(String t, Set<String> names) {
        Matcher spaced = matcher(SPACED_HEAD, t);
        if (spaced.lookingAt()) {
            String[] syllables = spaced.group(1).split(" ");
            for (int k = syllables.length; k >= 2; k--) {
                String joined = String.join("", java.util.Arrays.copyOf(syllables, k));
                if (names.contains(joined)) {
                    String raw = String.join(" ", java.util.Arrays.copyOf(syllables, k));
                    return new Head(joined, raw + " ", Format.SPACE);
                }
            }
        }
        Matcher m = matcher(COLON_HEAD, t);
        if (m.lookingAt()) {
            String name = colonTidy(m.group(1).strip());
            if (names.contains(name)) return new Head(name, m.group(), Format.COLON);
        }
        m = matcher(BRACKET_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1).strip())) {
            return new Head(m.group(1).strip(), m.group(), Format.BRACKET);
        }
        m = matcher(PERIOD_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(), Format.PERIOD);
        }
        m = matcher(HANGUL_PERIOD_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(), Format.PERIOD);
        }
        m = matcher(TAB_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(1), Format.SPACE);
        }
        m = matcher(MARK_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(), Format.COLON);
        }
        m = matcher(LABELED_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(), Format.SPACE);
        }
        // 띄어 쓴 두 낱말 이름 머리 — 「6번 배심원 뭐가요?」「김 형사 왜?」. 긴 이름부터 본다(2026-11-21 12인의 성난 사람들: 첫 낱말
        // 「6번」만 보던 탓에 배심원 대사가 앞 사람 대사로 붙었다)
        for (int end = Math.min(t.length() - 2, HEAD_NAME_MAX); end > 0; end--) {
            if (!Character.isWhitespace(t.charAt(end))) continue;
            String name = t.substring(0, end);
            if (name.indexOf(' ') < 0) break;
            if (names.contains(name)) {
                Matcher gap = matcher(SPACE_AFTER, t).region(end, t.length());
                return new Head(name, gap.lookingAt() ? t.substring(0, gap.end()) : name + " ", Format.SPACE);
            }
        }
        m = matcher(SPACE_HEAD, t);
        if (m.lookingAt() && names.contains(m.group(1))) {
            return new Head(m.group(1), m.group(), Format.SPACE);
        }
        // 「세라(아이를 보며) …」처럼 이름 바로 뒤에 괄호가 붙은 줄
        List<String> cued = new ArrayList<>();
        for (int end = 0; end < Math.min(t.length(), HEAD_NAME_MAX + 1); end++) {
            if ((t.charAt(end) == '(' || t.charAt(end) == '（') && names.contains(t.substring(0, end))) cued.add(t.substring(0, end));
        }
        if (cued.isEmpty()) return null;
        // 괄호까지 이름인 배역(「지우(너)」)이 함께 있으면 먼저 찾은 배역이다
        String name = cued.size() == 1 ? cued.getFirst() : names.stream().filter(cued::contains).findFirst().orElseThrow();
        return new Head(name, name, Format.SPACE);
    }

    /** 머리에서 찾는 이름의 가장 긴 길이. 이보다 긴 이름은 저장하지 못한다. */
    private static final int HEAD_NAME_MAX = ScriptRules.NAME_MAX;

    /** 부호뿐인 글 — 「댄 :」의 「:」. */
    private static final Pattern MARKS_ONLY = Pattern.compile("[:：;；\\-–—)）]++");
    /** 이름 뒤 띄어쓰기(뒤에 글이 있을 때). */
    private static final Pattern SPACE_AFTER = Pattern.compile("\\s++(?=\\S)");

    /** 쌍점 머리 앞 글머리표와 이름 뒤 괄호 — 「* 영식(민재):」「- 민수 (웃으며):」의 「*」「(민재)」. */
    private static final Pattern COLON_BULLET = Pattern.compile("[*•·\\-–]\\s*+");
    private static final Pattern COLON_PAREN = Pattern.compile("\\s*+[(（][^()（）]{1,10}+[)）]$");

    /** 쌍점 머리에서 글머리표와 이름 뒤 괄호를 뗀 이름. 떼고 남는 게 없으면 그대로다. */
    private static String colonTidy(String name) {
        Matcher bullet = matcher(COLON_BULLET, name);
        String s = bullet.lookingAt() && bullet.end() < name.length() ? name.substring(bullet.end()) : name;
        Matcher paren = matcher(COLON_PAREN, s);
        if (paren.find() && paren.start() > 0) s = s.substring(0, paren.start());
        return s.strip();
    }

    /** 여럿이 함께 말하는 배역 — 띄어쓰기형 대본에서 줄 앞에 두 번 넘게 나오면 받는다. */
    private static final Set<String> GROUP_SPEAKERS = Set.of("모두", "모두들", "다같이", "다함께", "전원");

    /** 흔한 말이지만 쌍점이 붙으면 배역인 말 — 「나: …」「모두: …」. */
    private static final Set<String> COLON_SPEAKERS = Set.of("나", "너", "저", "우리", "모두", "모두들", "다들", "함께", "다같이", "다 같이",
            "다함께", "아이들", "사람들", "전원", "소리", "목소리", "노래");

    private static String colonName(String t) {
        String name = group(COLON_HEAD, t);
        if (name == null) return null;
        name = colonTidy(name.strip());
        return nameLike(name) || COLON_SPEAKERS.contains(name) ? name : null;
    }

    static String standaloneName(String t) {
        if (t == null) return null;
        Matcher m = matcher(NAME_LINE, t);
        if (!m.matches()) return null;
        String name = m.group(1).strip();
        // 낱말 둘까지 — 둘째는 번호·기호(「남자 1」「병사 갑」)이거나 호칭·역할(「김 형사」「늙은 여자」), 또는 「7번 배심원」. 「모두 신나게」
        // 「에이코 왜」 같은 말 조각은 이름이 아니다(2026-11-21 희곡 재생).
        String[] parts = SPACE_RUN.split(name);
        if (parts.length > 2) return null;
        if (parts.length == 2 && !(matcher(NAME_SUFFIX, parts[1]).matches() || TITLE_WORDS.contains(parts[1])
                || matcher(JUROR_NUMBER, parts[0]).matches())) {
            return null;
        }
        return nameLike(name) && !scene(t) && !matcher(PLACE_PARTICLE, name).matches() ? name : null;
    }

    /** 대괄호로만 된 이름 줄 — 「[브래든]」「[ 여자 1 ]」. 안이 이름 줄 모양일 때만 이름이다(「[암전]」「[웃으며]」는 아니다). */
    private static final Pattern BRACKET_LINE = Pattern.compile("[\\[［]\\s*+([^\\[\\]［］]{1,14}+)[\\]］]");

    private static String bracketLineName(String t) {
        Matcher m = matcher(BRACKET_LINE, t);
        if (!m.matches()) return null;
        String name = standaloneName(m.group(1).strip());
        return name != null && !matcher(BRACKET_NOT, name).matches() && !told(name) ? name : null;
    }

    /** 대괄호 이름 줄로 받지 않는 행동 끝말 — 「[웃으며]」「[돌아서서]」「[사이]」. 「~다」는 서술 끝(「[웃는다]」)만 뺀다({@link #told}). */
    private static final Pattern BRACKET_NOT = Pattern.compile(".*(?:며|고|서|면|듯|채|게)|사이|암전|퇴장|등장|노래|음악");

    /** 이름 줄 끝의 쌍점·닫는 괄호를 뗀다 — 「민수:」「노아)」→ 민수·노아. 여는 괄호가 있으면(「민수 (V.O.)」) 그대로다. */
    private static String markless(String t) {
        if (t.length() < 2 || t.indexOf('(') >= 0 || t.indexOf('（') >= 0) return t;
        char end = t.charAt(t.length() - 1);
        return ":：)）".indexOf(end) >= 0 ? t.substring(0, t.length() - 1).stripTrailing() : t;
    }

    /** 이름으로 볼 수 있는 글 — 짧고, 글자가 있고, 문장 끝 부호가 없고, 흔한 말이 아니다. */
    static boolean nameLike(String name) {
        if (name == null || name.isBlank()) return false;
        int length = name.codePointCount(0, name.length());
        if (length > NAME_MAX) return false;
        if (!name.codePoints().anyMatch(Character::isLetter)) return false;
        if (matcher(SENTENCE_END, name).matches()) return false;
        // 네 글자 넘게 확실한 말끝(「~요」「~니다」「~까」…)으로 끝나면 이름이 아니라 말이다(「말씀해주시겠어요」). 「아주머니」「할아버지」는 이름이다.
        if (length >= 4 && matcher(SURE_SPEECH_END, name).matches()) return false;
        // 한자가 섞인 머리(「第22回定期公演」「김슬기作」)는 제목·지은이 표기다
        if (name.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) return false;
        if (SPACE_RUN.split(name).length > 3) return false;
        return !NOT_NAMES.contains(name);
    }

    /** 이 모양의 머리가 셋 이상이고 글이 있는 줄의 30% 이상인가. */
    private static boolean dominant(Map<String, Integer> heads, int nonEmpty) {
        int total = heads.values().stream().mapToInt(Integer::intValue).sum();
        return total >= 3 && total * 10 >= nonEmpty * 3;
    }

    /** 한 번만 나온 머리를 받을 만큼 짧은 이름 — 8자까지. */
    private static boolean shortName(String name) {
        return name.codePointCount(0, name.length()) <= 8;
    }

    /** 소개 없이 「이름 + 띄어쓰기」로 받을 이름 — 한글 1~5자, 조사·어미로 끝나지 않음. */
    /** 줄 앞에 와도 이름이 아닌 꾸밈말(「작은 방」「젊은 여자」의 「작은」). */
    private static final Set<String> ADJECTIVES = Set.of("작은", "많은", "좋은", "같은", "높은", "젊은", "늙은", "남은", "죽은", "붉은", "검은",
            "깊은", "넓은", "얇은", "적은", "낡은", "굵은", "밝은", "맑은", "짧은", "옅은", "싫은", "옳은", "굳은", "그런", "이런", "저런");
    /** 이름에도 흔한 끝 글자 — 이 끝이면 세 번 넘게 나와야 이름으로 받는다(「윤서」「은지」「하나」「수아」). */
    private static final List<String> NAME_OR_WORD_END = List.of("이", "서", "지", "나", "아", "야", "어", "니");
    /** 이름에는 오지 않는 조사·어미 끝. */
    private static final List<String> PARTICLE_END = List.of("는", "를", "을", "에", "요", "다", "도", "만", "고", "며", "면", "데", "게", "께",
            "랑", "와", "과", "로", "의", "처럼", "부터", "까지", "마다", "조차");

    /**
     * 띄어쓰기형 머리 낱말을 이름으로 받을까 — 줄 앞에 {@code count} 번 나온 낱말. 한글 7자까지(「싸이먼스팀슨」), 대문자 로마자(「JOHN」), 흔한 말·
     * 꾸밈말·만든 사람 말은 빼고, 한 글자는 다섯 번, 「~은」은 두 글자(「하은」「지은」)만 세 번, 이름에도 흔한 끝(「윤서」「은지」)은 세 번, 조사·어미
     * 끝은 받지 않는다. 2026-11-21 운영 대본: 띄어쓰기형인데 하이브리드가 못 맡은 대본의 놓친 이름 4만 2천 줄 중 2만 5천 줄이 「이·서·지·나·아」
     * 끝 이름이었다.
     */
    private static final Pattern PAIR_NAME = Pattern.compile("(\\p{IsHangul}{1,4}+)/(\\p{IsHangul}{1,4}+)");

    static boolean spaceName(String name, int count) {
        if (name == null || NOT_NAMES.contains(name) || matcher(CREDIT, name).matches() || ADJECTIVES.contains(name)) return false;
        if (matcher(CAPS_NAME, name).matches()) return count >= 3;
        // 두 배우가 나눠 맡는 배역(「해리/헤라」「크리스/케이트」) — 빗금 양쪽이 한글 이름이면 세 번 넘게 나올 때 받는다
        Matcher pair = matcher(PAIR_NAME, name);
        if (pair.matches()) return count >= 3 && !NOT_NAMES.contains(pair.group(1)) && !NOT_NAMES.contains(pair.group(2));
        if (!matcher(HANGUL_UP_TO_7, name).matches()) return false;
        int length = name.length();
        if (length == 1) return count >= 5;
        // 「분명히」「천천히」 — 세 글자 넘는 「~히」는 부사다(2026-11-24 운영 대본)
        if (length >= 3 && name.endsWith("히")) return false;
        // 받침 뒤 「은」「이」는 조사다(「얀은」「문이」「경찰이」). 받침 없는 끝(「지은」「하은」「윤서」)은 이름일 수 있다.
        if (name.endsWith("은")) return length == 2 && !batchim(name, length - 2) && count >= 3;
        if (name.endsWith("이") && length >= 2 && batchim(name, length - 2)) return count >= 8;
        if (name.endsWith("가")) return gaRole(name) && count >= 2;
        // 「~다」로 끝나는 이름(「헤다」「사우다」)은 다섯 번 넘게 나와야 받는다. 서술 끝(「잠근다」「있다」「했다」「그렇다」)은 아니다.
        if (name.endsWith("다")) return count >= 5 && !told(name) && "었았했였겠렇이하되".indexOf(name.charAt(length - 2)) < 0;
        if (PARTICLE_END.stream().anyMatch(name::endsWith)) return false;
        if (NAME_OR_WORD_END.stream().anyMatch(name::endsWith)) return count >= 3;
        return count >= 2;
    }

    /** {@code at} 자리 한글 음절에 받침이 있나. */
    private static boolean batchim(String s, int at) {
        char c = s.charAt(at);
        return c >= '\uAC00' && c <= '\uD7A3' && (c - 0xAC00) % 28 != 0;
    }

    /** 「~가」로 끝나는 직업 이름. */
    private static final List<String> GA_ROLES = List.of("작가", "화가", "소설가", "전문가", "사업가", "정치가", "평론가", "음악가", "성악가",
            "건축가", "탐험가", "여행가", "예술가", "혁명가", "작곡가", "연출가", "만화가", "번역가", "수집가", "애호가", "자본가", "법률가",
            // 「화가」 겹말 — 「화가」 끝만으로는 받지 않으므로 적어 둔다(SOMA-1434)
            "동양화가", "서양화가", "삽화가", "초상화가", "수채화가", "풍경화가", "거리화가");

    /**
     * 「~가」로 끝나는 직업 이름인가 — 직업 이름 그대로이거나, 세 글자 넘는 직업 이름(「소설가」「전문가」)이나 「작가」로 끝나는 말(「극작가」「방송작가」).
     * 두 글자 「화가」는 그대로일 때만이다 — 끝만 보던 탓에 지문 「통화가 끝난다.」의 「통화가」가 배역이 됐다(SOMA-1434, 「대화가」「영화가」도 같다).
     */
    private static boolean gaRole(String name) {
        return GA_ROLES.stream().anyMatch(role -> name.equals(role) || name.endsWith(role) && (role.length() >= 3 || role.equals("작가")));
    }

    private static boolean hangulName(String name) {
        // 조사·어미로 끝나는 낱말(「민수는」「했다」)만 거른다 — 「윤서」「은지」처럼 이름에 흔한 끝 글자는 둔다
        // 「~가」는 조사(「민수가」)지만 직업 이름(「작가」「극작가」「화가」)은 받는다 — 2026-11-21 희곡 재생에서 「극작가」를 놓쳤다
        boolean particleGa = name.endsWith("가") && !gaRole(name);
        return matcher(HANGUL_UP_TO_5, name).matches() && !NOT_NAMES.contains(name)
                && !name.endsWith("는") && !name.endsWith("은") && !particleGa && !name.endsWith("를")
                && !name.endsWith("을") && !name.endsWith("에") && !name.endsWith("요") && !name.endsWith("다");
    }

    // ── 두세 낱말 머리 ──────────────────────────────────

    /** 두세 낱말 머리의 낱말 — 한글 1~6자. 첫 낱말은 「6번」도. */
    private static final Pattern PHRASE_WORD = Pattern.compile("\\p{IsHangul}{1,6}");
    private static final Pattern PHRASE_FIRST = Pattern.compile("\\p{IsHangul}{1,6}|\\d{1,2}번");
    /** 두세 낱말 머리 뒤 번호 — 「가해 학생 1」「병사 갑 A」의 「1」「A」. */
    private static final Pattern PHRASE_LABEL = Pattern.compile("[0-9]{1,2}|[A-Z]");
    /** 사람을 주어로 세운 머리 끝 조사 한 글자 — 「피해 학생이 …」「가해 학생 1의 …」. */
    private static final String PHRASE_PARTICLES = "이가은는을를의도와과랑";

    /**
     * 줄 앞 두세 낱말 묶음(SOMA-1434) — 「피해 학생 …」「가해 학생 1 …」「이전 학교 교사 …」「6번 배심원 …」. 낱말 둘·셋 묶음이고, 바로 뒤에 번호가
     * 오면 번호까지다. 뒤에 글이 있어야 한다. {@code particled}면 묶음 끝(낱말이나 번호)에 조사 한 글자가 붙은 줄(「피해 학생이 …」「가해 학생 1이 …」)의
     * 조사 뗀 묶음을 낸다.
     */
    static List<String> phrases(String t, boolean particled) {
        String[] w = t.split(" ", 5);
        List<String> out = new ArrayList<>();
        if (w.length < 2 || !matcher(PHRASE_FIRST, w[0]).matches()) return out;
        for (int k = 2; k <= Math.min(3, w.length - 1); k++) {
            String before = String.join(" ", java.util.Arrays.copyOf(w, k - 1));
            String last = w[k - 1];
            if (particled && particleTail(last, PHRASE_WORD)) out.add(before + " " + last.substring(0, last.length() - 1));
            if (!matcher(PHRASE_WORD, last).matches()) break;
            String phrase = before + " " + last;
            String next = w[k];
            if (particled) {
                if (k + 1 < w.length && particleTail(next, PHRASE_LABEL)) out.add(phrase + " " + next.substring(0, next.length() - 1));
            } else {
                out.add(k + 1 < w.length && matcher(PHRASE_LABEL, next).matches() ? phrase + " " + next : phrase);
            }
        }
        return out;
    }

    /**
     * 묶음의 낱말이 모두 이름 낱말인가 — 두 글자 이상이고, 흔한 말이 아니고, 조사·어미로 끝나지 않는다. 첫 낱말은 꾸밈말(「젊은」)·「6번」도, 끝 번호는
     * 묻지 않는다. 한 글자 낱말은 글자 사이를 띄운 이름(「도 른」)이나 성(「김 형사」)이라 다른 규칙이 맡는다. 둘째 낱말부터 부르는 말이면 이름이 아니라
     * 상대를 부르며 시작한 대사다(「민수 지수야 어디 가?」).
     */
    private static boolean phraseWords(String phrase) {
        String[] words = unlabeled(phrase).split(" ");
        for (int k = 0; k < words.length; k++) {
            boolean firstOk = k == 0 && (words[k].matches("\\d{1,2}번") || ADJECTIVES.contains(words[k]));
            if (words[k].length() < 2 || NOT_NAMES.contains(words[k]) || !firstOk && !hangulName(words[k])) return false;
            if (k > 0 && calling(words[k])) return false;
        }
        return true;
    }

    /** 부르는 말인가 — 「지수야」「하린아」「하린이여」. 「윤아」「수아」 같은 두 글자 이름과 받침 없는 글자 뒤 「아」(「김수아」)는 이름으로 둔다. */
    private static boolean calling(String word) {
        int length = word.length();
        return word.endsWith("야") || word.endsWith("이여") || length >= 3 && word.endsWith("아") && batchim(word, length - 2);
    }

    /** 배우 표기 앞의 이름 머리 — 「이전 학교 교사 도현 배우 서윤아.」의 「이전 학교 교사」(낱말 셋과 번호까지). */
    private static final Pattern CREDIT_HEAD = Pattern.compile(
            "((?:\\d{1,2}번|\\p{IsHangul}{1,6}+)(?: \\p{IsHangul}{1,6}+){0,2}(?: [0-9]{1,2}| [A-Z])?) (?:\\p{IsHangul}{2,4}+ 배우|[(（]\\p{IsHangul}{2,4}+ 배우[)）]) (?=\\S)");

    /** 줄이 아는 두세 낱말 이름 + 조사 한 글자로 시작하나 — 「피해 학생이 …」「가해 학생 1의 …」. */
    private static boolean phraseSubject(String t, Set<String> known) {
        for (String name : known) {
            if (name.indexOf(' ') < 0 || t.length() < name.length() + 2 || !t.startsWith(name)) continue;
            char after = t.charAt(name.length() + 1);
            if (PHRASE_PARTICLES.indexOf(t.charAt(name.length())) >= 0 && (Character.isWhitespace(after) || after == ',' || after == '，')) return true;
        }
        return false;
    }

    /** 낱말이 {@code stem} 모양 + 조사 한 글자인가. */
    private static boolean particleTail(String word, Pattern stem) {
        return word.length() >= 2 && PHRASE_PARTICLES.indexOf(word.charAt(word.length() - 1)) >= 0
                && matcher(stem, word.substring(0, word.length() - 1)).matches();
    }

    /** 번호를 뗀 묶음 — 「가해 학생 1」→「가해 학생」. */
    private static String unlabeled(String phrase) {
        int gap = phrase.lastIndexOf(' ');
        return matcher(PHRASE_LABEL, phrase.substring(gap + 1)).matches() ? phrase.substring(0, gap) : phrase;
    }

    /**
     * 「이름 + 띄어쓰기」 대본에서 두세 낱말을 이름으로 받는다(SOMA-1434). 같은 묶음(번호는 빼고 센다)이 두 번 이상, 조사가 붙은 줄까지 {@link #SPACE_HEAD_MIN}번
     * 이상 줄 앞에 나오고, 그 첫 낱말로 시작하는 줄의 80% 이상이 이 묶음(조사가 붙은 「피해 학생이 …」 포함)이면 묶음까지가 이름이다. 번호가 다르면 다른 배역이다(「가해 학생
     * 1」「가해 학생 2」, 한 번만 나와도). 번호 없는 묶음은 번호 배역이 있으면 두 번 이상일 때만 받는다. 더 긴 묶음이 그 줄의 80% 이상이면 긴 쪽이다(「이전
     * 학교 교사」). 낱말이 흔한 말이거나 조사·어미로 끝나면 말이다(「아니 그게」). 운영 대본에서 첫 낱말만 이름으로 받아 「피해」가 배역, 「학생 소은 …」이
     * 대사가 되고 「가해 학생 1·2·3」이 한 배역으로 합쳐졌다.
     */
    private static Set<String> phraseNames(Map<String, Integer> heads, Map<String, Integer> subjects, Map<String, Integer> firstWords, int nonEmpty) {
        Map<String, Integer> family = new LinkedHashMap<>();
        heads.forEach((phrase, n) -> family.merge(unlabeled(phrase), n, Integer::sum));
        Map<String, Integer> subjectFamily = new HashMap<>();
        subjects.forEach((phrase, n) -> subjectFamily.merge(unlabeled(phrase), n, Integer::sum));
        List<String> bases = new ArrayList<>(family.keySet());
        bases.sort(java.util.Comparator.comparingInt((String base) -> -base.split(" ").length));
        Set<String> taken = new HashSet<>();
        Set<String> out = new LinkedHashSet<>();
        for (String base : bases) {
            int n = family.get(base);
            int covered = n + subjectFamily.getOrDefault(base, 0);
            if (n < 2 || covered < SPACE_HEAD_MIN || covered * 50 < nonEmpty) continue;
            String[] words = base.split(" ");
            if (!phraseWords(base)) continue;
            if (taken.stream().anyMatch(longer -> longer.startsWith(base + " ") && family.get(longer) * 10 >= n * 8)) continue;
            if (covered * 10 < firstWords.getOrDefault(words[0], 0) * 8) continue;
            taken.add(base);
            boolean numbered = heads.keySet().stream().anyMatch(phrase -> !phrase.equals(base) && unlabeled(phrase).equals(base));
            heads.forEach((phrase, count) -> {
                if (unlabeled(phrase).equals(base) && (!phrase.equals(base) || !numbered || count >= 2)) out.add(phrase);
            });
        }
        return out;
    }

    /**
     * 띄어쓰기 첫 낱말 뒤가 거의 늘 서술인가(SOMA-1434) — 그 낱말로 시작한 줄 셋 중 둘 이상이 서술({@link #toldRest})이면 이름이 아니라 지문의 첫
     * 낱말이다(「통화가 끝난다.」「학교 종소리가 거꾸로 들린다.」). 소개에 적힌 이름은 그대로다.
     */
    private static boolean mostlyTold(String name, Map<String, Integer> first, Map<String, Integer> told, Set<String> castNames) {
        int n = first.getOrDefault(name, 0);
        return n > 0 && !castNames.contains(name) && told.getOrDefault(name, 0) * 3 >= n * 2;
    }

    // ── 도우미 ─────────────────────────────────────────

    /** 지문 말투인가 — 서술 끝(「~다.」「~음」)이고 대사 말투 끝이 아니다. 한글이 없는 줄(영어 대본)은 물음·느낌표가 없으면 지문이다. */
    public static boolean directionLike(String t) {
        if (t.codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL)) {
            return !t.contains("?") && !t.contains("!");
        }
        // 「~다.」「~국.」처럼 마침표나 서술로 끝나면 지문. 대사 말투로 끝나거나 부호 없이 끝나는 줄(노랫말)은 아니다.
        return !speechEnd(t) && matcher(CLOSED, t).matches();
    }

    /** 줄 앞 한 글자씩 띄운 글의 이어 붙인 앞부분들(2글자 이상). 「베 티 가 …」→ 베티, 베티가. */
    private static List<String> spacedPrefixes(String t) {
        Matcher m = matcher(SPACED_HEAD, t);
        if (!m.lookingAt()) return List.of();
        String[] syllables = m.group(1).split(" ");
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder(syllables[0]);
        for (int k = 1; k < syllables.length; k++) {
            b.append(syllables[k]);
            out.add(b.toString());
        }
        return out;
    }

    /** 두 칸 이상 띄우거나 탭으로 떨어진 줄 앞 낱말. */
    private static String wideName(String t) {
        Matcher m = matcher(WIDE_HEAD, t);
        if (!m.lookingAt()) return null;
        String gap = m.group(2);
        return gap.length() >= 2 || gap.indexOf('\t') >= 0 ? m.group(1) : null;
    }

    private static int firstContent(Text text) {
        for (int i = 0; i < text.size(); i++) {
            if (!text.blank(i)) return i;
        }
        return -1;
    }

    /**
     * 「민수 (창밖을 본다)」「민수 : (한숨)」「[민수] (웃는다)」 — 아는 이름 머리 뒤가 괄호 지시 하나뿐인 줄의 이름. 아니면 null. 괄호 길이는
     * 묻지 않는다(블록 이름 줄 판정은 괄호 12자까지라 긴 행동 지시 뒤 대사가 앞 사람 몫이 됐다 — 2026-11-22 r4 대조).
     */
    static String actionHeadName(String t, Set<String> known) {
        String inside = tailParen(t);
        if (inside == null) return null;
        String s = t.stripTrailing();
        int open = s.length() - inside.length() - 2;
        if (open <= 0) return null;
        String head = s.substring(0, open).strip();
        if (head.endsWith(":") || head.endsWith("：")) head = head.substring(0, head.length() - 1).strip();
        if (head.startsWith("[") && head.endsWith("]")) head = head.substring(1, head.length() - 1).strip();
        return known.contains(head) ? head : null;
    }

    /** 「[민수]」「[어린 민수]」만 있는 줄의 아는 이름(괄호 안 끝 이름). 아니면 null. */
    static String bracketNameLine(String t, Set<String> known) {
        Matcher m = matcher(BRACKET_NAME_LINE, t);
        if (!m.matches()) return null;
        String inside = m.group(1).strip();
        if (known.contains(inside)) return inside;
        for (String name : known) {
            if (name.codePointCount(0, name.length()) >= 2 && inside.endsWith(name)) return name;
        }
        return null;
    }

    /** 이름 + 괄호 지시 줄 뒤 이어 받을 사람 — 블록 대본은 블록, 아니면 이어지는 말(지문 말투면 지문). 이름이 없으면 둘 다 끊는다. */
    private record Handover(String block, String chain) {
        static Handover to(String acting, boolean blockFormat) {
            if (acting == null) return new Handover(null, null);
            return blockFormat ? new Handover(acting, null) : new Handover(null, acting);
        }
    }

    /** 인용·전달 끝말(「~다고」「~라고」「~냐고」「~자고」)로 끝나는 네 글자 넘는 말. */
    private static boolean quoteEnd(String name) {
        return name.length() >= 4 && (name.endsWith("다고") || name.endsWith("라고") || name.endsWith("냐고") || name.endsWith("자고"));
    }

    /** 배역 이름 + 조사 한 글자(「유현이」「미유키가」「미유키의」)인가. */
    static boolean particled(String name, Set<String> names) {
        if (name.length() < 2) return false;
        return names.contains(name.substring(0, name.length() - 1)) && "이가은는을를의도와과랑".indexOf(name.charAt(name.length() - 1)) >= 0;
    }

    /**
     * 낱말 사이를 탭으로 띄운 원문을 고른다 — PDF·한글 글자 뽑기가 띄어쓰기 대신 탭을 넣은 대본(「꾸밈없는⇥…⇥…」)은 탭 머리 규칙이 서술 줄의 첫 낱말을
     * 배역으로 받았다(2026-11-24 운영 대본: 배역 119명). 탭이 셋 넘는 줄이 글 줄의 20% 이상이고, 탭 사이에 공백이 낀 넓은 틈(「유현⇥ ⇥ 대사」)이
     * 다섯 줄 넘게 있을 때만 — 줄 앞 넓은 틈은 이름 구분 탭 하나로, 나머지 탭은 띄어쓰기로 바꾼다. 줄 번호는 그대로다.
     */
    public static List<NumberedLine> untab(List<NumberedLine> lines) {
        int content = 0;
        int tabby = 0;
        int wide = 0;
        for (NumberedLine line : lines) {
            String t = line.text();
            if (t.isBlank()) continue;
            content++;
            if (t.chars().filter(c -> c == '\t').count() >= 3) tabby++;
            if (matcher(WIDE_TAB_HEAD, t).lookingAt()) wide++;
        }
        if (content == 0 || tabby * 5 < content || wide <= 5) return lines;
        List<NumberedLine> out = new ArrayList<>(lines.size());
        for (NumberedLine line : lines) {
            String t = line.text();
            Matcher head = matcher(WIDE_TAB_HEAD, t);
            String fixed = head.lookingAt()
                    ? head.group(1) + "\t" + t.substring(head.end()).replace('\t', ' ')
                    : t.replace('\t', ' ');
            out.add(fixed.equals(t) ? line : new NumberedLine(line.no(), fixed));
        }
        return out;
    }

    /** 줄 앞 이름 + 탭 사이에 공백이 낀 넓은 틈(「유현⇥ ⇥ 」「유현⇥ ⇥」). */
    private static final Pattern WIDE_TAB_HEAD = Pattern.compile("([^\\s]++)\\t[ ]++\\t[ ]*+");

    /** 「/」로 두 번 넘게 나눈 괄호 — 노랫말. */
    private static boolean lyrics(String t) {
        return t.chars().filter(c -> c == '/').count() >= 2;
    }

    /** 괄호를 열고 닫지 않은 줄(여러 줄 괄호 지문의 시작). 노랫말 괄호는 아니다. */
    private static boolean opensParen(String t) {
        if (!(t.startsWith("(") || t.startsWith("（")) || lyrics(t)) return false;
        long open = t.chars().filter(c -> c == '(' || c == '（').count();
        long close = t.chars().filter(c -> c == ')' || c == '）').count();
        return open > close;
    }

    /** {@code from} 줄에서 연 괄호가 빈 줄 없이 네 줄 안에서 닫히는 줄. 없으면 -1. */
    private static int parenClose(Text text, int from) {
        for (int j = from + 1; j < text.size() && j <= from + 4 && text.adjacent(j - 1, j); j++) {
            String t = text.get(j);
            if (t.indexOf(')') >= 0 || t.indexOf('）') >= 0) return j;
        }
        return -1;
    }

    /** 끝 괄호 지시를 뗀 말 — 「같이 가자! (손을 내민다)」→「같이 가자!」. 괄호뿐이면 그대로. */
    static String withoutTailParen(String t) {
        String inside = tailParen(t);
        if (inside == null) return t;
        String s = t.stripTrailing();
        String head = s.substring(0, s.length() - inside.length() - 2).strip();
        return head.isEmpty() ? t : head;
    }

    /**
     * 독백 대본 제목에서 화자 이름을 꺼낸다 — 「햄릿 독백」「오필리어의 독백」→ 햄릿·오필리어, 「[독백] 서진」「독백: 서진」→ 서진. 없으면 null.
     * 풀규칙에서 이름을 못 찾은 독백이 「화자」로 남던 자리다(정답 셋 7지점은 이름이 제목에만 있었다).
     */
    public static String monologueName(String title) {
        if (title == null) return null;
        String t = clean(title);
        Matcher before = matcher(TITLE_BEFORE, t);
        String name = null;
        if (before.find()) {
            name = before.group(1);
        } else {
            Matcher after = matcher(TITLE_AFTER, t);
            if (after.find() && after.end() == t.length()) name = after.group(1);
        }
        return name != null && nameLike(name) && !name.equals("독백") ? name : null;
    }

    /**
     * 한 줄에 여러 사람 대사를 이어 쓴 원문을 나눈다(풀규칙) — 「에이코 뭐고?  준코 띄엄띄엄 보고 있다. 키요코 …」. 줄 안에서 두 칸 이상 띄운 뒤나
     * 문장 끝 부호 뒤에 아는 배역 이름 + 띄어쓰기가 오면 거기서 자른다. 두 칸 띄운 자리가 대본에 세 번 이상 있을 때만 한다 — 보통 대본의
     * 「몰라. 민수 너는 알아?」를 자르지 않으려는 것이다(그런 줄이 글 줄의 2% 이상일 때만). 나뉜 조각은 이어진 번호를 받는다(빈 줄 자리는 번호를 하나 건너뛴다).
     */
    public static List<NumberedLine> splitTurns(List<NumberedLine> lines, Set<String> names) {
        List<String> sorted = names.stream().filter(n -> !n.isBlank()).sorted((a, b) -> b.length() - a.length()).toList();
        if (sorted.isEmpty()) return lines;
        String alternation = String.join("|", sorted.stream().map(Pattern::quote).toList());
        Pattern wide = Pattern.compile("(?<=\\S)[^\\S\\n]{2,}+(?=(?:" + alternation + ")[\\s(（:：])");
        Pattern boundary = Pattern.compile("(?<=\\S)[^\\S\\n]{2,}+(?=(?:" + alternation + ")[\\s(（:：])|(?<=[.?!…~])[^\\S\\n]++(?=(?:" + alternation + ")[\\s(（:：])");
        int wideLines = 0;
        int content = 0;
        for (NumberedLine line : lines) {
            String c = clean(line.text());
            if (!c.isEmpty()) content++;
            if (matcher(wide, c).find()) wideLines++;
        }
        if (wideLines < 3 || wideLines * 50 < content) return lines;
        List<NumberedLine> out = new ArrayList<>();
        int next = 0;
        int previousNo = Integer.MIN_VALUE;
        for (NumberedLine line : lines) {
            if (previousNo != Integer.MIN_VALUE && line.no() != previousNo + 1) next++;
            previousNo = line.no();
            String[] pieces = boundary.split(clean(line.text()));
            if (pieces.length <= 1) {
                out.add(new NumberedLine(++next, line.text()));
                continue;
            }
            for (String piece : pieces) {
                if (!piece.isBlank()) out.add(new NumberedLine(++next, piece.strip()));
            }
        }
        return out;
    }

    /** 이름 머리 바로 뒤 배우 표기 — 「민준 배우 」「(민준 배우) 」. 뒤에 글이 있어야 한다. */
    private static final Pattern ACTOR_CREDIT = Pattern.compile(
            "(?:[(（][^\\S\\n]*+\\p{IsHangul}{2,4}+[^\\S\\n]++배우[^\\S\\n]*+[)）]|\\p{IsHangul}{2,4}+[^\\S\\n]++배우)[^\\S\\n]++(?=\\S)");

    /**
     * 이름 머리 바로 뒤의 배우 표기를 지운다(풀규칙, SOMA-1434) — 「가해 학생 1 민준 배우 아니, …」→「가해 학생 1 아니, …」, 「(민준 배우)」도. 대본이 배역의 첫
     * 대사에 맡은 배우를 적은 모양이다. 아는 배역 머리({@link #head}, 「도 른」처럼 글자 사이를 띄운 이름도) 바로 뒤만, 그 배역이 처음 말하는 줄에서만 보고,
     * 그런 배역이 둘 이상이고 배역의 절반 이상일 때만 한다 — 한 배역의 대사 「민수 영화 배우 될 거야.」나 뒤 대사 「… 유명한 배우 알아?」를 자르지 않으려는
     * 것이다. 줄 번호는 그대로다.
     */
    public static List<NumberedLine> dropActorCredits(List<NumberedLine> lines, Set<String> names) {
        Map<Integer, String> credits = new HashMap<>();
        Set<String> spoken = new HashSet<>();
        for (int k = 0; k < lines.size(); k++) {
            String c = clean(lines.get(k).text());
            Head h = c.isEmpty() ? null : head(c, names);
            if (h == null || !spoken.add(h.name)) continue;
            int at = Math.min(c.length(), h.header.length());
            while (at < c.length() && Character.isWhitespace(c.charAt(at))) at++;
            Matcher credit = matcher(ACTOR_CREDIT, c).region(at, c.length());
            if (credit.lookingAt()) credits.put(k, credit.group());
        }
        if (credits.size() < 2 || credits.size() * 2 < names.size()) return lines;
        List<NumberedLine> out = new ArrayList<>(lines);
        credits.forEach((k, credit) -> {
            String raw = lines.get(k).text();
            int at = raw.indexOf(credit);
            String c = clean(raw);
            out.set(k, new NumberedLine(lines.get(k).no(), at >= 0 ? raw.substring(0, at) + raw.substring(at + credit.length())
                    : c.substring(0, c.indexOf(credit)) + c.substring(c.indexOf(credit) + credit.length())));
        });
        return out;
    }

    /** 장면 표기 줄인가. */
    private static boolean scene(String t) {
        return matcher(SCENE, t).matches() || matcher(BRACKET_SCENE, t).matches() || matcher(SCENE_MORE, t).matches();
    }

    /** 이름 줄의 괄호가 목소리 표시가 아닌 행동인가 — 「도윤 (창밖을 본다)」. 괄호가 없으면 아니다. */
    private static boolean actionParen(String t) {
        String inside = tailParen(t);
        return inside != null && !inside.isBlank() && !matcher(VOICE_MARK, inside).matches();
    }

    /**
     * 줄 끝 괄호의 안쪽 — 끝이 닫는 괄호(뒤 공백 허용)이고, 그 앞 마지막 닫는 괄호 뒤에서 처음 여는 괄호부터 끝 괄호 앞까지다. 없으면 null.
     * 「도윤 (창밖을 본다)」→「창밖을 본다」. 정규식 「.*?[(（]([^)）]*)[)）]\\s*」와 같고 되짚기가 없다.
     */
    static String tailParen(String t) {
        String s = t.stripTrailing();
        if (s.isEmpty() || ")）".indexOf(s.charAt(s.length() - 1)) < 0) return null;
        int close = s.length() - 1;
        int from = Math.max(s.lastIndexOf(')', close - 1), s.lastIndexOf('）', close - 1)) + 1;
        for (int k = from; k < close; k++) {
            if (s.charAt(k) == '(' || s.charAt(k) == '（') return s.substring(k + 1, close);
        }
        return null;
    }

    /**
     * 대사 말투로 끝나는가 — 끝 따옴표 하나와 끝의 「.!?…~」를 걷은 뒤, 걷은 것에 「?!~」가 있거나 남은 글이 대사 끝말(「~요」「~야」「♪」…)로
     * 끝난다. 정규식 「.*(?:[?!~♪]|요|…)[.!?…~]*["”’']?」와 같고 되짚기가 없다 — 다만 줄 가운데 유니코드 줄 구분(U+2028)이 있어도
     * 판정한다(정규식의 「.」이 그 글자를 넘지 못해 늘 아니라고 했다, 운영 대본 4줄).
     */
    static boolean speechEnd(String t) {
        String s = t;
        if (!s.isEmpty() && "\"”’'".indexOf(s.charAt(s.length() - 1)) >= 0) s = s.substring(0, s.length() - 1);
        int end = s.length();
        while (end > 0 && ".!?…~".indexOf(s.charAt(end - 1)) >= 0) end--;
        for (int k = end; k < s.length(); k++) {
            if ("?!~".indexOf(s.charAt(k)) >= 0) return true;
        }
        String head = s.substring(0, end);
        return SPEECH_ENDINGS.stream().anyMatch(head::endsWith);
    }

    /** 서술 지문 말투인가(이름으로 시작하는 줄의 나머지). */
    private static boolean narrative(String body) {
        return matcher(NARRATIVE, body).matches() && !speechEnd(body);
    }

    /**
     * 이름 줄 바로 밑에 숫자만 있는 줄(「119」)은 쪽 번호가 아니라 그 사람의 말이다. 하나 작거나 하나 큰 쪽 번호가 글에 있으면 쪽이 넘어가는
     * 자리에 이름 줄이 걸린 것으로 보고 쪽 번호로 둔다.
     */
    private static boolean spokenNumber(Text text, int i, Set<String> names, Set<Integer> pages) {
        if (i == 0 || !text.adjacent(i - 1, i) || !matcher(NUMBER_ONLY, text.get(i)).matches()) return false;
        String above = standaloneName(text.get(i - 1));
        if (above == null || !names.contains(above)) return false;
        int number = Integer.parseInt(text.get(i));
        return !pages.contains(number - 1) && !pages.contains(number + 1);
    }

    /** 쪽 번호 모양의 줄에 적힌 번호들. */
    private static Set<Integer> pageNumbers(Text text) {
        Set<Integer> pages = new HashSet<>();
        for (int i = 0; i < text.size(); i++) {
            if (text.blank(i) || !matcher(PAGE, text.get(i)).matches()) continue;
            Matcher page = matcher(NUMBER, text.get(i));
            if (page.find()) pages.add(Integer.parseInt(page.group()));
        }
        return pages;
    }

    /** 쪽 번호 줄 바로 앞뒤인가. */
    private static boolean pageNear(Text text, int i) {
        for (int k = Math.max(0, i - 2); k <= Math.min(text.size() - 1, i + 2); k++) {
            if (k != i && !text.blank(k) && matcher(PAGE, text.get(k)).matches()) return true;
        }
        return false;
    }

    private static Format format(int[] hits) {
        int total = 0;
        int best = -1;
        for (Format f : List.of(Format.COLON, Format.BRACKET, Format.PERIOD, Format.BLOCK, Format.SPACE)) {
            total += hits[f.ordinal()];
            if (best < 0 || hits[f.ordinal()] > hits[best]) best = f.ordinal();
        }
        if (total == 0) return Format.NONE;
        return hits[best] * 10 >= total * 8 ? Format.values()[best] : Format.MIXED;
    }

    private static boolean previousDialogue(Map<Integer, Row> rows, int previousNo) {
        Row previous = rows.get(previousNo);
        return previous == null || previous.kind() == Kind.DIALOGUE;
    }

    private static String group(Pattern pattern, String t) {
        Matcher m = matcher(pattern, t);
        return m.lookingAt() ? m.group(1) : null;
    }

    private static String digitless(String t) {
        return matcher(DIGITS, t).replaceAll("#");
    }

    /** 쪽 번호 바로 옆에서 숫자만 바뀌며 세 번 이상 나오는 줄 — 반복 쪽 머리글. */
    private static boolean pageHeader(Text text, int i, Map<String, Integer> repeats) {
        String t = text.get(i);
        return hasDigit(t) && repeats.getOrDefault(digitless(t), 0) >= 3 && between(t, 4, 60) && pageNear(text, i);
    }

    private static boolean hasDigit(String t) {
        return t.chars().anyMatch(Character::isDigit);
    }

    private static boolean between(String t, int min, int max) {
        int length = t.codePointCount(0, t.length());
        return length >= min && length <= max;
    }

    private static Row row(int no, Kind kind) {
        return new Row(no, kind, "", "");
    }

    /** 판단용 글 — NFC, 보이지 않는 글자 제거, 앞뒤 공백 제거. 머리는 조립이 원문에서 다시 찾는다. */
    public static String clean(String raw) {
        String nfc = Normalizer.normalize(raw == null ? "" : raw, Normalizer.Form.NFC);
        return matcher(WIDE_SPACE, matcher(INVISIBLE, nfc).replaceAll("")).replaceAll(" ").strip();
    }
}
