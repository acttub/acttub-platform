package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import com.acttub.actingapi.platform.schema.ScriptSource;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class ScriptDtos {
    private ScriptDtos() {
    }

    /**
     * 기기가 나눈 대본을 한 요청으로 보낸다. 줄의 {@code character_index} 는 {@code characters} 의 자리(0부터)이고
     * 대사 줄에만 있다. {@code ordinal} 은 1부터 배열 순서와 같다.
     */
    record ReadingScriptCreateRequest(
            @NotNull UUID requestId,
            @NotNull @Schema(maxLength = ScriptRules.TITLE_MAX) @Size(max = ScriptRules.TITLE_MAX) String title,
            @NotNull ReadingScriptSourceInput source,
            @NotNull String rawText,
            @NotNull List<@NotNull @Valid ReadingScriptCharacterInput> characters,
            @NotNull List<@NotNull @Valid ReadingScriptLineInput> lines) {
    }

    record ReadingScriptCharacterInput(@NotNull String name) {
    }

    record ReadingScriptLineInput(
            @NotNull Integer ordinal,
            @NotNull ReadingScriptLineKindInput kind,
            @Schema(nullable = true) Integer characterIndex,
            @NotNull @Schema(maxLength = ScriptRules.LINE_MAX) String text) {
    }

    /** 값 이름은 DB CHECK 값이자 API 값이다({@link ScriptSource}). */
    enum ReadingScriptSourceInput {
        file,
        paste,
        typed,
        sample
    }

    /** 값 이름은 DB CHECK 값이자 API 값이다({@link ScriptLineKind}). */
    enum ReadingScriptLineKindInput {
        dialogue,
        direction,
        scene
    }

    /**
     * 줄 하나의 종류·배역·글을 고친다(SOMA-669). 보낸 항목만 바꾼다. 대사가 아니게 바꾸면 배역은 저절로 빠지고,
     * 대사로 바꾸면 기존 배역 id 나 새 배역 이름이 있어야 한다(원래 대사였으면 빼도 된다).
     */
    record ReadingScriptLinePatch(
            @Schema(nullable = true) ReadingScriptLineKindInput kind,
            @Schema(nullable = true) UUID characterId,
            @Schema(nullable = true) String characterName,
            @Schema(nullable = true, maxLength = ScriptRules.LINE_MAX) String text) {
    }

    /** 줄 하나를 둘로 나눈다(SOMA-785). 앞 글은 그 줄에 남고 뒤 글은 바로 뒤의 새 줄이 된다. */
    record ReadingScriptLineSplit(
            @NotNull @Schema(maxLength = ScriptRules.LINE_MAX) String firstText,
            @NotNull @Schema(maxLength = ScriptRules.LINE_MAX) String secondText) {
    }

    /** 고른 줄 바로 아래에 새 줄을 넣는다(SOMA-816). 대사면 배역이 있고 지문·장면이면 배역이 없다. */
    record ReadingScriptLineInsert(
            @NotNull ReadingScriptLineKindInput kind,
            @Schema(nullable = true) UUID characterId,
            @Schema(nullable = true) String characterName,
            @NotNull @Schema(maxLength = ScriptRules.LINE_MAX) String text) {
    }

    /** 제목과 배역의 이름·목소리만 고친다. 보낸 항목만 바꾸고 줄은 받지 않는다. */
    record ReadingScriptPatch(
            @Schema(nullable = true, maxLength = ScriptRules.TITLE_MAX) @Size(max = ScriptRules.TITLE_MAX) String title,
            List<@NotNull @Valid CharacterPatchInput> characters) {
    }

    /**
     * 배역 하나의 수정. {@code voice_preset} 은 <b>키가 있을 때만</b> 바꾼다 — {@code null} 을 보내면 "자동"으로
     * 돌아가고, 키를 빼면 그대로다. 그래서 record 가 아니라 setter 가 있는 클래스다(있고 없음을 가른다).
     */
    @Schema(name = "ReadingScriptCharacterPatch")
    static final class CharacterPatchInput {
        private UUID id;
        private String name;
        private String voicePreset;
        private boolean voicePresetSet;

        @NotNull
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        public UUID getId() {
            return id;
        }

        @JsonProperty("id")
        public void setId(UUID id) {
            this.id = id;
        }

        @Schema(nullable = true)
        public String getName() {
            return name;
        }

        @JsonProperty("name")
        public void setName(String name) {
            this.name = name;
        }

        @Schema(nullable = true, maxLength = 32)
        @JsonProperty("voice_preset")
        public String getVoicePreset() {
            return voicePreset;
        }

        @JsonProperty("voice_preset")
        public void setVoicePreset(String voicePreset) {
            this.voicePreset = voicePreset;
            this.voicePresetSet = true;
        }

        @Schema(hidden = true)
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isVoicePresetSet() {
            return voicePresetSet;
        }
    }

    /** 대본 상세. 등록·수정도 이 모양을 돌려주고, 앱은 응답으로 화면을 덮는다. 원문은 싣지 않는다. */
    record ReadingScript(UUID id, String title, @Schema(implementation = ScriptSource.class) String source,
            List<ReadingScriptCharacter> characters, List<ReadingScriptLine> lines,
            @Schema(description = "「장면으로 찾기」의 장면, 순서대로. 장면 줄이 있으면 그 줄이 경계이고 없으면 지문이 경계다(지문 경계의 대사 5개 미만 장면은 이웃에 붙는다). 대사가 없는 장면은 없다")
            List<ReadingScriptScene> scenes,
            int recordingCount,
            @Schema(nullable = true, description = "가장 최근에 시작한 진행 중 회차. 진행 중 회차는 한 대본에 여럿일 수 있다") UUID openSessionId,
            @Schema(nullable = true) ReadingScriptLastSession lastSession, Instant createdAt, Instant updatedAt) {
    }

    /** @param voicePreset 상대역 목소리 프리셋 id. {@code null} 이면 자동 */
    record ReadingScriptCharacter(UUID id, String name, int order, @Schema(nullable = true) String voicePreset,
            @Schema(description = "내 배역이 아닐 때 읽을 목소리 자리(M1~M5·F1~F5). voice_preset 이 자리면 그 값, 아니면 자동 값이다 — 대본의 모든 배역을 저장 순서로 돌며 고정값과 앞서 준 값을 뺀 채, 성별을 알면 그 성별의 자리 1→5 에서, 모르면 적은 쪽 성별의 자리나 F1·M1·F2·M2… 순환에서 고른다(reading.cast)")
            String voice,
            @Schema(nullable = true,
                    allowableValues = {"m", "f"},
                    description = "대본에서 읽은 배역의 성별(m 남·f 여). 나누기 작업이 채우고, 모르거나 다른 경로로 만든 대본이면 null")
            String gender,
            @Schema(nullable = true,
                    allowableValues = {"child", "young", "adult", "senior"},
                    description = "대본에서 읽은 배역의 나이대(child 어린이·young 10~20대·adult 30~50대·senior 노년). 모르면 null")
            String ageBand,
            int dialogueCount,
            @Schema(description = "함께 말하는 줄의 묶음 배역(「지해, 연수」·「모두」)이면 그 줄을 함께 말하는 배역들의 id(둘 이상), 보통 배역이면 빈 배열. 묶음 배역은 보통 배역 뒤에 온다. 그 줄의 character_id 는 묶음 배역이다(SOMA-709)")
            List<UUID> memberIds,
            @Schema(description = "원문에 배역 이름이 없어 나누기 작업이 임시 이름(「화자」)을 붙인 독백 배역이면 true. 이름을 고치면(PATCH 의 characters[].name) false 가 된다. 앱은 이 배역의 이름을 배우에게 묻는다(SOMA-597)")
            boolean unnamed) {
    }

    /** 장면 하나. 화면 이름은 {@code title}, 없으면 기기가 번호로 부른다(「장면 2」). */
    record ReadingScriptScene(@Schema(description = "1부터") int no,
            @Schema(nullable = true, description = "막·장 머리 줄의 글. 지문으로 나눈 장면과 첫 머리 줄 앞의 대사는 null") String title,
            @Schema(description = "장면 안 첫 대사 줄") UUID startLineId,
            @Schema(description = "장면 안 마지막 대사 줄") UUID endLineId, int dialogueCount) {
    }

    /**
     * @param dialogueNo 대사 번호 — 대사 줄만 센 순번(1부터). 지문·장면은 {@code null}
     * @param lang 대사의 말(ISO 639-1 두 글자). 모르거나 한국어만 있는 줄이면 {@code null} — 앱은 표시 언어로 읽는다 (SOMA-751)
     * @param speech 상대역 목소리가 읽고 받아쓰기와 견줄 글(예: 로마자 아랍어를 아랍 문자로). {@code null} 이면 text
     */
    record ReadingScriptLine(UUID id, int ordinal, @Schema(implementation = ScriptLineKind.class) String kind,
            @Schema(nullable = true) UUID characterId, String text, @Schema(nullable = true) Integer dialogueNo,
            @Schema(nullable = true) String lang, @Schema(nullable = true) String speech) {
    }

    /** 대본 상세와 카드가 함께 보는 마지막 회차. */
    record ReadingScriptLastSession(UUID id, @Schema(implementation = ReadingSessionStatus.class) String status,
            List<UUID> myCharacterIds, List<String> myCharacterNames, Instant startedAt,
            @Schema(nullable = true) Instant endedAt) {
    }

    /**
     * 목록의 카드 하나.
     *
     * @param myCharacterNames 마지막 회차의 내 배역. 회차가 없으면 비어 있다("배역 미선택")
     * @param lastPracticedAt 마지막 회차의 마지막 갱신 시각. 회차가 없으면 {@code null}("N월 N일 업로드")
     * @param status 상태 칩 — {@code reading} 연습 중 · {@code completed} 연습 완료 · {@code no_cast} 배역 선택
     */
    record ReadingScriptCard(UUID id, String title, List<String> myCharacterNames, int dialogueCount,
            int recordingCount, @Schema(nullable = true) Instant lastPracticedAt, Instant lastActivityAt,
            @Schema(allowableValues = {"reading", "completed", "no_cast"}) String status, Instant createdAt,
            Instant updatedAt) {
    }

    /**
     * @param totalCount 검색과 무관한 전체 대본 수 — 머리의 "전체 N개"
     * @param inProgressCount 열린 회차가 있는 대본 수 — 머리의 "연습 중 M개"
     */
    record ReadingScriptList(List<ReadingScriptCard> scripts, int totalCount, int inProgressCount) {
    }
}
