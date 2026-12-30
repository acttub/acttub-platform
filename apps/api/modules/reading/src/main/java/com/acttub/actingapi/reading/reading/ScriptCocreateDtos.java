package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 찍을 대사 같이 만들기의 요청·응답 (SOMA-721). 요청은 unknown key 를 거부한다. */
final class ScriptCocreateDtos {
    private ScriptCocreateDtos() {
    }

    enum SampleScriptExperience {
        beginner,
        exam,
        experienced
    }

    enum SampleScriptGender {
        female,
        male,
        unspecified
    }

    enum SampleScriptGoal {
        hobby,
        audition,
        professional
    }

    /**
     * @param emotion 비었거나 「잘 모르겠어요」면 서버가 고른다
     * @param situation 비었거나 「아무거나 좋아요」면 서버가 고른다
     * @param characterCount 내 배역 포함 1~4명. 1명은 독백. 기본 1
     * @param lengthMinutes 1·3·10분(추정치). 기본 1
     */
    record SampleScriptCreateRequest(@NotNull UUID requestId,
            @Schema(nullable = true) SampleScriptExperience experience,
            @Min(5) @Max(120) @Schema(nullable = true) Integer age, @Schema(nullable = true) SampleScriptGender gender,
            @Schema(nullable = true) SampleScriptGoal goal, @Size(max = 20) @Schema(nullable = true) String emotion,
            @Size(max = 200) @Schema(nullable = true) String situation,
            @Size(max = 300) @Schema(nullable = true) String direction,
            @Min(1) @Max(4) @Schema(nullable = true) Integer characterCount,
            @Schema(nullable = true, description = "1·3·10분") Integer lengthMinutes) {
    }

    /** @param text 비면 배역 수·분량만 바꾼다. 셋 다 그대로면 422 sample_script_no_change */
    record SampleScriptRevisionRequest(@NotNull @Min(1) Integer baseVersion,
            @Size(max = 500) @Schema(nullable = true) String text,
            @Min(1) @Max(4) @Schema(nullable = true) Integer characterCount,
            @Schema(nullable = true, description = "1·3·10분") Integer lengthMinutes) {
    }

    record SampleScriptRestoreRequest(@NotNull @Min(1) Integer version) {
    }

    record SampleScriptCharacter(String name, String gender, String ageBand, boolean mine) {
    }

    /** @param character 대사의 배역 이름. 장면·지문은 {@code null} */
    record SampleScriptLine(String kind, String character, String text) {
    }

    /** 설계도에서 장면 정보로 쓸 칸. */
    record SampleScriptDesign(String relation, String incident, String prop, String myObjective, String otherReason, String turnAction) {
    }

    /**
     * @param estimatedSeconds 대사 5자 = 1초로 어림한 낭독 시간. 실제 배우로 보정하지 않은 추정치다
     * @param revisionsLeft 남은 무료 수정
     * @param dailyLeft 오늘(한국 시간 자정부터) 더 만들 수 있는 대본 수. 0이면 만들기가 429다
     * @param freeLimited 무료 한도가 걸리는 회원인가. 0일 때 만들기가 {@code free_sample_script_daily_limit} 이면 {@code true}
     * @param note 이 버전을 만든 수정의 한 줄 설명. 첫 버전은 {@code null}
     * @param scriptId 확정해 저장한 「내 대본」. 아직이면 {@code null}
     */
    record SampleScript(
            UUID id,
            int version,
            int versionCount,
            String title,
            String scene,
            List<SampleScriptCharacter> characters,
            List<SampleScriptLine> lines,
            SampleScriptDesign design,
            String emotion,
            String situation,
            int characterCount,
            int lengthMinutes,
            int estimatedSeconds,
            int revisionsUsed,
            int revisionsLeft,
            @Schema(description = "오늘(한국 시간 자정부터) 더 만들 수 있는 대본 수. 0이면 만들기가 429다") int dailyLeft,
            @Schema(description = "무료 한도가 걸리는 회원인가. false 면 daily_left 는 Pro 등의 한도로 센 값이다") boolean freeLimited,
            @Schema(nullable = true) String note,
            @Schema(nullable = true) UUID scriptId,
            Instant createdAt) {

        static SampleScript of(ScriptCocreateService.View view) {
            CocreatedScript script = view.script();
            CocreatedScript.Design d = script.design();
            return new SampleScript(view.id(), view.version(), view.versionCount(), script.title(), script.scene(),
                    script.characters().stream()
                            .map(role -> new SampleScriptCharacter(role.name(), role.gender(), role.ageBand(), role.mine()))
                            .toList(),
                    script.lines().stream().map(line -> new SampleScriptLine(line.kind(), line.character(), line.text())).toList(),
                    new SampleScriptDesign(d.relation(), d.incident(), d.prop(), d.myObjective(), d.otherReason(), d.turnAction()),
                    view.emotion(), view.situation(), view.characterCount(), view.minutes(), view.estimatedSeconds(),
                    view.revisionsUsed(), view.revisionsLeft(), view.dailyLeft(), view.freeLimited(), view.note(), view.scriptId(),
                    view.createdAt());
        }
    }

    record SampleScriptLimits(int dailyLeft, boolean freeLimited) {
    }

    enum PendingSampleScriptStatus {
        making, ready
    }

    record PendingSampleScript(PendingSampleScriptStatus status, Instant createdAt, @Schema(nullable = true) SampleScript sampleScript) {
        static PendingSampleScript of(ScriptCocreateService.Pending pending) {
            return pending.sampleScript() == null
                    ? new PendingSampleScript(PendingSampleScriptStatus.making, pending.createdAt(), null)
                    : new PendingSampleScript(PendingSampleScriptStatus.ready, pending.createdAt(), SampleScript.of(pending.sampleScript()));
        }
    }

    record SampleScriptSaved(UUID id, UUID scriptId) {
    }
}
