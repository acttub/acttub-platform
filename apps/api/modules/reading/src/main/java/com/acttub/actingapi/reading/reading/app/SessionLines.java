package com.acttub.actingapi.reading.reading.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.CharacterGender;
import com.acttub.actingapi.reading.reading.domain.VoiceAssignment;

/**
 * 리딩 회차 구간의 대사 줄과 그 줄을 읽을 목소리. 한 번 읽어 두고 다음 상대 대사, 지금 줄에서 떨어진 거리, 줄 하나의 글을 묻는다.
 *
 * <p>상대 대사는 앱(apps/mobile lib/reading/play-runner.ts 「primeSpeech」)과 같은 규칙으로 고른다 — 내 배역이 아니고 나를 포함한 묶음
 * 배역도 아닌 줄, 목소리는 그 배역의 자리, 글은 {@link VoiceText#parts}. 여러 말로 나눠 읽는 줄은 조각마다 따로 요청하므로 미리
 * 만들 줄로 고르지도, 거리에 세지도 않는다.
 */
public final class SessionLines {
    /** 앱이 요청할 모양 그대로의 한 줄. */
    public record Line(String text, String preset) {}

    /** 대본의 배역 하나. */
    public record Role(UUID id, String voicePreset, CharacterGender gender, List<UUID> memberIds) {}

    /** 구간의 대사 줄 하나. */
    public record Dialogue(UUID id, UUID characterId, String text, String speech) {}

    /** @param partner 앱이 상대역 목소리로 읽는 줄(목소리를 정하지 못한 줄도 든다) */
    private record Row(UUID id, List<String> parts, String preset, boolean partner) {
        /** 한 번에 읽는 상대 대사면 그 줄, 아니면 {@code null}. */
        Line whole() {
            return partner && preset != null && parts.size() == 1 && !parts.getFirst().isEmpty() ? new Line(parts.getFirst(), preset) : null;
        }
    }

    private final List<Row> rows;
    private final UUID currentLineId;

    private SessionLines(List<Row> rows, UUID currentLineId) {
        this.rows = rows;
        this.currentLineId = currentLineId;
    }

    /**
     * @param roles 대본의 배역 전부, 저장 순서대로(목소리 배정이 이 순서를 쓴다)
     * @param dialogues 회차 구간의 대사 줄, 순서대로
     * @param currentLineId 지금 읽는 줄. 끝난 회차면 {@code null}
     */
    public static SessionLines of(List<Role> roles, List<Dialogue> dialogues, List<UUID> myCharacterIds, UUID currentLineId) {
        Set<UUID> mine = new HashSet<>(myCharacterIds);
        List<String> voices = VoiceAssignment.assign(roles.stream()
                .map(role -> new VoiceAssignment.Cast(role.voicePreset(), role.gender())).toList());
        Map<UUID, String> voiceOf = new HashMap<>();
        Set<UUID> partners = new HashSet<>();
        for (int i = 0; i < roles.size(); i++) {
            Role role = roles.get(i);
            voiceOf.put(role.id(), voices.get(i));
            if (!mine.contains(role.id()) && Collections.disjoint(role.memberIds(), mine)) partners.add(role.id());
        }
        return new SessionLines(dialogues.stream()
                .map(line -> new Row(line.id(), VoiceText.parts(line.text(), line.speech()), voiceOf.get(line.characterId()),
                        partners.contains(line.characterId())))
                .toList(), currentLineId);
    }

    /** 읽을 때의 지금 줄. 끝난 회차면 {@code null}. */
    public UUID currentLineId() {
        return currentLineId;
    }

    /** 구간의 줄 하나를 읽을 글과 목소리. 내 배역의 줄도 준다. 없는 줄·조각이면 {@code null}. */
    public Line line(UUID lineId, int part) {
        int at = indexOf(lineId);
        if (at < 0) return null;
        Row row = rows.get(at);
        return part >= 0 && part < row.parts.size() ? new Line(row.parts.get(part), row.preset) : null;
    }

    /** 줄의 자리. 없으면 -1. */
    public int indexOf(UUID lineId) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id.equals(lineId)) return i;
        return -1;
    }

    /**
     * 글과 목소리가 같은 상대 대사의 자리. 여러 번 나오면 지금 줄부터 가장 가까운 앞자리, 앞에 없으면 마지막으로 지나온 자리다.
     * 없으면 -1.
     */
    public int indexOf(Line wanted) {
        int current = indexOf(currentLineId);
        int passed = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (!wanted.equals(rows.get(i).whole())) continue;
            if (i >= current) return i;
            passed = i;
        }
        return passed;
    }

    /** 이 회차에서 읽는 글과 목소리인지. 여러 말로 나눠 읽는 줄의 조각과 내 배역의 줄도 센다. */
    public boolean reads(Line wanted) {
        return rows.stream().anyMatch(row -> wanted.preset().equals(row.preset) && row.parts.contains(wanted.text()));
    }

    /** 그 자리 뒤의 상대 대사 {@code count}줄. */
    public List<Line> after(int at, int count) {
        List<Line> next = new ArrayList<>();
        for (int i = at + 1; at >= 0 && i < rows.size() && next.size() < count; i++) {
            Line line = rows.get(i).whole();
            if (line != null) next.add(line);
        }
        return next;
    }

    /**
     * 그 자리가 지금 줄보다 상대 대사 몇 줄 앞인지. 지금 줄이거나 지나온 줄이면 0, 바로 다음 상대 대사면 1이다. 자리나 지금 줄을
     * 모르면 {@code null} — 모르면 막지 않는다.
     */
    public Integer ahead(int at, UUID currentLineId) {
        int current = indexOf(currentLineId);
        if (at < 0 || current < 0) return null;
        int before = 0;
        for (int i = current; i < at; i++) if (rows.get(i).whole() != null) before++;
        return before;
    }

    /**
     * 상대 대사 전부. 무료 배우의 재연습 회차를 이미 만든 목소리만으로 끝까지 읽을 수 있는지 볼 때 쓴다. 여러 말로 나눠 읽는 줄이나
     * 목소리 없는 줄이 하나라도 있으면 {@code null} — 그런 회차는 열지 않는다.
     */
    public List<Line> partners() {
        List<Line> all = new ArrayList<>();
        for (Row row : rows) {
            if (!row.partner) continue;
            if (row.preset == null || row.parts.size() != 1) return null;
            if (row.whole() != null) all.add(row.whole());
        }
        return all;
    }
}
