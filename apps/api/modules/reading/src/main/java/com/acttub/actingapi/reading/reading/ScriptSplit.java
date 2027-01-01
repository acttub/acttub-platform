package com.acttub.actingapi.reading.reading;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.reading.reading.SplitRows.Kind;
import com.acttub.actingapi.reading.reading.SplitRows.Row;

/**
 * 대본 글을 배역과 대사로 나눈다 (reading.script 「나누기 작업」). 모델을 부르지 않고 원문 모양만 본다: 줄마다 판정하고({@link RuleSplit}),
 * 화자를 다듬고({@link SplitRows}), 대본으로 조립하고({@link SplitDraft}), 묶음 배역과 독백을 정리한 뒤 줄의 말을 붙인다
 * ({@link RuleLanguage}). 같은 글이면 늘 같은 결과다. 배역의 성별은 여기서 모른 채로 둔다({@link LateCastTraits}).
 */
final class ScriptSplit {

    /** 나눈 대본이나 나누지 못한 까닭. 하나만 있다. */
    public record Result(ScriptDraft draft, ScriptImportFailure failure) {
        private static Result failed(ScriptImportFailure failure) {
            return new Result(null, failure);
        }
    }

    private ScriptSplit() {
    }

    /**
     * @param fileName 원본 파일 이름. 붙여넣은 글이면 {@code null}
     * @param skipScriptCheck 「그래도 나누기」로 다시 온 글인가. 산문처럼 보여도 대본 아님으로 거르지 않는다
     */
    public static Result of(String title, String rawText, String source, String fileName, boolean skipScriptCheck) {
        // 제목이 「○○ 독백」이면 산문처럼 쓴 글도 거르지 않고 그 사람의 독백으로 나눈다
        String monologue = RuleSplit.monologueName(title);
        boolean rejectProse = !skipScriptCheck && monologue == null;
        // 낱말 사이를 탭으로 띄운 원문은 띄어쓰기로 고르고, 화면 폭에서 잘린 줄은 먼저 잇는다. 붙여넣기·한글·워드 원문도 PDF 를 복사해 끊긴
        // 글이 많아 파일 종류와 상관없이 쓴다. 끊김이 보이지 않는 원문은 unwrap 이 그대로 둔다
        List<NumberedLine> lines = RuleSplit.unwrap(RuleSplit.untab(NumberedLine.of(rawText)));
        // 한 줄에 여러 사람 대사를 이어 쓴 원문은 사람마다 줄을 나눈다(배역은 먼저 한 번 나눠 본 이름)
        RuleSplit.Result rule = RuleSplit.full(lines, rejectProse);
        List<NumberedLine> turns = RuleSplit.splitTurns(lines, new HashSet<>(rule.roster()));
        if (!turns.equals(lines)) {
            lines = turns;
            rule = RuleSplit.full(lines, rejectProse);
        }
        if (rule.dialogues() == 0) {
            return Result.failed(ScriptImportFailure.NOT_SCRIPT);
        }
        // 배역 첫 대사의 배우 표기(「가해 학생 1 민준 배우 …」)는 대사 글에 남기지 않는다. 나누기는 표기가 있는 원문으로 하고(한 번만 나온 배역도
        // 표기로 찾는다) 조립은 지운 줄로 한다. 줄 번호는 같다
        lines = RuleSplit.dropActorCredits(lines, new HashSet<>(rule.roster()));
        Map<Integer, Row> rows = new HashMap<>(rule.rows());
        // 배역이 한도를 넘는 글은 조립하기 전에 거른다. 조립은 줄마다 배역을 견줘, 이름이 줄마다 다른 글에서 오래 걸린다
        if (rows.values().stream().filter(row -> row.kind() == Kind.DIALOGUE).map(Row::speaker).distinct().count() > ScriptRules.CHARACTERS_MAX) {
            return Result.failed(ScriptImportFailure.SCRIPT_TOO_LONG);
        }
        List<String> roster = rule.roster();
        // 이름 없는 독백의 「화자」는 원문에 없는 것이 정상이라 원문 근거를 묻지 않는다
        boolean named = !roster.equals(List.of(Monologue.PLACEHOLDER));
        if (!named && monologue != null) {
            rows.replaceAll((no, row) -> row.kind() == Kind.DIALOGUE ? new Row(no, Kind.DIALOGUE, monologue, row.header()) : row);
            roster = List.of(monologue);
        }
        SplitRows.sounds(rows);
        if (named) {
            SplitRows.ground(lines, rows);
        }
        SplitRows.fillSpeakers(lines, rows);
        SplitDraft.Assembly assembly = SplitDraft.assembleWithHeads(title, rawText, source, lines, rows, roster, fileName);
        Map<Integer, Row> grouped = SplitDraft.groupHeads(lines, rows, assembly.heads());
        if (!grouped.isEmpty()) {
            rows.putAll(grouped);
            assembly = SplitDraft.assembleWithHeads(title, rawText, source, lines, rows, roster, fileName);
        }
        // 배역이 하나뿐이면 독백이라 문장마다 한 줄로 나눈다. 원문에 없는 「화자」면 배우가 이름을 정하게 표시해 둔다
        ScriptDraft draft = Monologue.split(SpeakerGroups.apply(assembly.draft()));
        ScriptRules.Rejection rejection = ScriptRules.check(draft);
        if (rejection != null) {
            return Result.failed(switch (rejection) {
                case NO_CHARACTERS -> ScriptImportFailure.NO_CHARACTERS;
                case TOO_LONG -> ScriptImportFailure.SCRIPT_TOO_LONG;
                case INVALID_CHARACTERS -> ScriptImportFailure.FAILED;
            });
        }
        return new Result(RuleLanguage.tag(draft), null);
    }
}
