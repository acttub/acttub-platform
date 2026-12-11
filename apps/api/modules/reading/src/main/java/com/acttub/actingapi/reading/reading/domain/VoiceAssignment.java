package com.acttub.actingapi.reading.reading.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.acttub.actingapi.platform.schema.CharacterGender;

/**
 * 상대역 목소리 (reading.cast). 배역마다 「내 배역이 아닐 때 읽을 목소리」를 정한다. 대본의 모든 배역을 저장 순서로
 * 세워 정하므로 어느 배역으로 연습하든 같은 배역은 같은 목소리다.
 *
 * <p>목소리 자리는 성별마다 다섯이다 — 여자 F1~F5, 남자 M1~M5(SOMA-1265). 자동(저장값 NULL) 배역의 규칙은 성별과 자리
 * 번호 순서만 쓰고 나이대는 쓰지 않는다. 앱이 같은 규칙을 그대로 따라 한다.
 * <ol>
 *   <li>고정한 자리(목록 안의 값만)를 먼저 「쓴 것」으로 센다.</li>
 *   <li>자동 배역을 저장 순서로 돌며, 성별을 알면 그 성별의 자리 1→5 가운데 아직 쓰지 않은 첫 자리를 준다. 그 성별을 다
 *       썼으면 자리 1이다(겹침 허용).</li>
 *   <li>성별을 모르면, 대본에서 성별을 아는 배역과 앞서 성별을 짐작해 준 배역을 세어 적은 쪽 성별의 자리 1→5에서 2와 같이
 *       준다. 양쪽 수가 같으면 F1·M1·F2·M2… 순환을 이어 돌되 쓴 자리는 건너뛴다. 다 썼으면 순환 자리의 값을 그대로 준다.</li>
 *   <li>준 값도 「쓴 것」에 더한다.</li>
 * </ol>
 *
 * <p>저장값은 32자 이내 아무 문자열이지만(ScriptRules), 자리가 아니면 자동으로 다룬다. 그런 값은 쓴 것으로 세지 않는다.
 */
public final class VoiceAssignment {

    private static final List<String> AUTO_ROTATION = List.of("F1", "M1", "F2", "M2", "F3", "M3", "F4", "M4", "F5", "M5");

    private static final List<String> FEMALE = List.of("F1", "F2", "F3", "F4", "F5");
    private static final List<String> MALE = List.of("M1", "M2", "M3", "M4", "M5");

    private VoiceAssignment() {
    }

    /**
     * 배역 하나의 입력.
     *
     * @param preset 저장된 자리. {@code null} 은 자동
     * @param gender 모르면 {@code null}
     */
    public record Cast(String preset, CharacterGender gender) {
    }

    /**
     * @param cast 배역들, 저장 순서대로
     * @return 같은 순서의 목소리. 자리면 그 값, 아니면 위 규칙의 값
     */
    public static List<String> assign(List<Cast> cast) {
        Set<String> used = new HashSet<>();
        for (Cast role : cast) {
            if (known(role.preset())) {
                used.add(role.preset());
            }
        }
        int male = 0;
        int female = 0;
        for (Cast role : cast) {
            CharacterGender gender = role.gender();
            if (gender == CharacterGender.MALE) {
                male++;
            } else if (gender == CharacterGender.FEMALE) {
                female++;
            }
        }
        List<String> voices = new ArrayList<>(cast.size());
        int pointer = 0;
        for (Cast role : cast) {
            if (known(role.preset())) {
                voices.add(role.preset());
                continue;
            }
            String pick;
            List<String> slots = slots(role.gender());
            if (slots == null && male != female) {
                CharacterGender fewer = male < female ? CharacterGender.MALE : CharacterGender.FEMALE;
                slots = slots(fewer);
                if (fewer == CharacterGender.MALE) {
                    male++;
                } else {
                    female++;
                }
            }
            if (slots != null) {
                pick = slots.stream().filter(preset -> !used.contains(preset)).findFirst().orElse(slots.getFirst());
            } else {
                pick = null;
                for (int step = 0; step < AUTO_ROTATION.size(); step++) {
                    String candidate = AUTO_ROTATION.get((pointer + step) % AUTO_ROTATION.size());
                    if (!used.contains(candidate)) {
                        pick = candidate;
                        pointer += step + 1;
                        break;
                    }
                }
                if (pick == null) {
                    pick = AUTO_ROTATION.get(pointer % AUTO_ROTATION.size());
                    pointer++;
                }
            }
            used.add(pick);
            voices.add(pick);
        }
        return voices;
    }

    private static boolean known(String preset) {
        return preset != null && AUTO_ROTATION.contains(preset);
    }

    private static List<String> slots(CharacterGender gender) {
        if (gender == null) {
            return null;
        }
        return switch (gender) {
            case MALE -> MALE;
            case FEMALE -> FEMALE;
        };
    }
}
