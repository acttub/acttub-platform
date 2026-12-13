package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.acttub.actingapi.platform.schema.CharacterGender;
import com.acttub.actingapi.reading.reading.domain.VoiceAssignment.Cast;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VoiceAssignmentTest {

    private static final CharacterGender M = CharacterGender.MALE;
    private static final CharacterGender F = CharacterGender.FEMALE;

    @Test
    @DisplayName("reading.cast: 성별을 모르는 배역 넷은 배역 순서로 F1·M1·F2·M2다")
    void unknownGenderRotatesInCharacterOrder() {
        assertThat(voices(presets(null, null, null, null))).containsExactly("F1", "M1", "F2", "M2");
    }

    @Test
    @DisplayName("reading.cast: 둘째 배역을 F3으로 고정하면 F1·F3·M1·F2다(고정값은 순환에서 빠진다)")
    void aPinnedSlotLeavesTheRotation() {
        assertThat(voices(presets(null, "F3", null, null))).containsExactly("F1", "F3", "M1", "F2");
        assertThat(voices(presets("M3", null, null))).as("니나를 M3으로: 나머지는 자동 순환").containsExactly("M3", "F1", "M1");
    }

    @Test
    @DisplayName("reading.cast: 자리가 아닌 값(\"ELEVEN\")은 자동이고 쓴 것으로 세지 않으며, 같은 자리를 두 배역에 줄 수 있다")
    void nonSlotValuesAreAutoAndSlotsMayRepeat() {
        assertThat(voices(presets("ELEVEN", "M2", "M2"))).containsExactly("F1", "M2", "M2");
        assertThat(VoiceAssignment.assign(List.of(new Cast("ELEVEN", M), auto(M)))).containsExactly("M1", "M2");
    }

    @Test
    @DisplayName("reading.cast: 자동 배역이 열 하나면 열한째는 F1로 돌아간다")
    void theRotationWrapsAfterTenSlots() {
        assertThat(voices(Collections.nCopies(11, null)))
                .containsExactly("F1", "M1", "F2", "M2", "F3", "M3", "F4", "M4", "F5", "M5", "F1");
    }

    @Test
    @DisplayName("reading.cast: 윤서 f·태오 m·할머니 f 는 F1·M1·F2다(나이대는 배정에 쓰지 않는다)")
    void knownGenderTakesTheFirstUnusedSlotOfThatGender() {
        assertThat(VoiceAssignment.assign(List.of(auto(F), auto(M), auto(F)))).containsExactly("F1", "M1", "F2");
    }

    @Test
    @DisplayName("reading.cast: 남자 둘은 M1·M2, 자동 남자 뒤에 M1을 고정한 배역이 있으면 자동 남자는 M2다")
    void usedAndPinnedSlotsAreSkipped() {
        assertThat(VoiceAssignment.assign(List.of(auto(M), auto(M)))).containsExactly("M1", "M2");
        assertThat(VoiceAssignment.assign(List.of(auto(M), pinned("M1"))))
                .as("고정값은 뒤에 있어도 먼저 쓴 것으로 센다").containsExactly("M2", "M1");
    }

    @Test
    @DisplayName("reading.cast: 그 성별 자리를 다 쓰면 자리 1이다 — 남자 여섯은 M1·M2·M3·M4·M5·M1")
    void exhaustedGenderFallsBackToSlotOne() {
        assertThat(VoiceAssignment.assign(Collections.nCopies(6, auto(M))))
                .containsExactly("M1", "M2", "M3", "M4", "M5", "M1");
        assertThat(VoiceAssignment.assign(List.of(pinned("F1"), pinned("F2"), pinned("F3"), pinned("F4"), pinned("F5"),
                auto(F)))).last().isEqualTo("F1");
    }

    @Test
    @DisplayName("reading.cast: 남자(M1) 뒤 성별 모르는 둘은 F1·F2다(쓴 M1을 건너뜀)")
    void unknownGenderAfterAMaleTakesFemaleThenRotates() {
        assertThat(VoiceAssignment.assign(List.of(auto(M), auto(null), auto(null)))).containsExactly("M1", "F1", "F2");
        assertThat(VoiceAssignment.assign(List.of(auto(null), auto(null), auto(F))))
                .as("순환이 가져간 F1 을 성별 자리도 건너뛴다(SOMA-912: 여자가 하나라 첫 모름 배역은 남자)").containsExactly("M1", "F1", "F2");
    }

    @Test
    @DisplayName("SOMA-912: 여자 둘과 성별 모를 배역 하나면 그 배역은 남자 자리 1이다")
    void unknownGenderTakesTheFewerGender() {
        assertThat(VoiceAssignment.assign(List.of(auto(F), auto(F), auto(null)))).containsExactly("F1", "F2", "M1");
        assertThat(VoiceAssignment.assign(List.of(auto(M), auto(M), auto(null)))).containsExactly("M1", "M2", "F1");
    }

    @Test
    @DisplayName("reading.cast: 순환도 다 쓰면 건너뛰지 않고 순환 자리의 값을 다시 쓴다")
    void unknownGenderRepeatsTheRotationWhenEverythingIsUsed() {
        List<Cast> cast = new ArrayList<>();
        for (String preset : List.of("F1", "M1", "F2", "M2", "F3", "M3", "F4", "M4", "F5", "M5")) {
            cast.add(pinned(preset));
        }
        cast.add(auto(null));
        cast.add(auto(null));
        assertThat(VoiceAssignment.assign(cast).subList(10, 12)).containsExactly("F1", "M1");
    }

    private static Cast auto(CharacterGender gender) {
        return new Cast(null, gender);
    }

    private static Cast pinned(String preset) {
        return new Cast(preset, null);
    }

    private static List<String> presets(String... values) {
        return Arrays.asList(values);
    }

    private static List<String> voices(List<String> presets) {
        return VoiceAssignment.assign(presets.stream().map(VoiceAssignmentTest::pinned).toList());
    }
}
