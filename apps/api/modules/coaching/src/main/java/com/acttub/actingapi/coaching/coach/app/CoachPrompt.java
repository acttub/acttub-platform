package com.acttub.actingapi.coaching.coach.app;

import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.platform.observability.ActorNameRedaction;
import com.acttub.actingapi.platform.resource.AppResources;

/** 코치 지시문 맨 앞의 배우 칸: 배우가 저장한 프로필과 지난 연습에서 이어받은 것. */
public final class CoachPrompt {

    /**
     * 배우 프로필 블록의 지시문. 완성된 프로필이 있는 세션에만 붙는다({@link #actorProfileBlock}).
     * 시스템 프롬프트가 아니라 블록 안에 두는 이유는 부재 시 동일성이다 — 프로필이 없는 세션의
     * 프롬프트는 이 기능이 생기기 전과 글자 하나 다르지 않아야 한다.
     */
    private static final String ACTOR_PROFILE_TEXT = AppResources.text("/coach/coach-block-actor-profile.txt").strip();


    /**
     * 지난 것을 담는 칸의 상한. 넘으면 앞에서부터 자른다 — 지난 연습이 길다고 이번
     * 대화의 예산을 밀어내면 안 된다.
     */
    private static final int PRIOR_CONTEXT_MAX_CHARS = 1200;

    /** 순서가 프롬프트에 그대로 나간다. */
    private static final java.util.LinkedHashMap<String, String> MEMORY_LABELS =
            new java.util.LinkedHashMap<>();

    static {
        MEMORY_LABELS.put("gender", "성별");
        MEMORY_LABELS.put("age", "나이");
        MEMORY_LABELS.put("goal", "배우가 말한 목표");
        MEMORY_LABELS.put("blockage", "배우가 반복해서 고른 막히는 지점");
        MEMORY_LABELS.put("wants", "배우가 코치에게 바라는 것");
        MEMORY_LABELS.put("habits", "자주 짚인 버릇");
        MEMORY_LABELS.put("avoid", "배우가 아니라고 한 것(다시 꺼내지 않는다)");
        MEMORY_LABELS.put("tone", "배우의 말투");
        MEMORY_LABELS.put("speech_self", "배우가 스스로 말하는 자기 화법");
        MEMORY_LABELS.put("speech_actual", "실제로 말한 방식");
    }

    private CoachPrompt() {
    }

    /**
     * 배우가 직접 저장한 프로필을 프롬프트에 넣는다.
     *
     * <p><b>완성된 프로필에만 붙는다.</b> 없으면 공백 하나도 더하지 않는다 — 게스트와 프로필을 아직
     * 채우지 않은 회원의 프롬프트는 바이트 단위로 전과 같다({@link #priorContextBlock} 과 같은 이유:
     * 빈 제목만 남기면 모델이 그 자리를 지어내 채운다).
     *
     * <p>기억 블록과 <b>따로</b> 둔다. 기억은 지난 연습에서 정리된 참고 사항이고 1,200자에서 잘리지만,
     * 이것은 배우가 지금 저장해 둔 값이라 잘리면 안 되고 기억과 다르면 이쪽이 이긴다. 값은 한국어
     * 표시말 그대로 싣는다 — 응답 언어는 기존 정책이 대화를 보고 정한다.
     */
    static String actorProfileBlock(ActorProfile profile) {
        if (profile == null) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        lines.add("## 배우 프로필");
        lines.add(ACTOR_PROFILE_TEXT);
        lines.add("- 이름: " + profile.name());
        lines.add("- 성별: " + profile.gender());
        lines.add("- 만 나이: " + profile.age() + "세");
        lines.add("- 추구하는 방향: " + String.join(", ", profile.directions()));
        lines.add("- 연기 경력: " + profile.experience());
        lines.add("- 최종 목표: " + profile.goal());
        return String.join("\n", lines) + "\n\n";
    }

    /** 바깥 기록에 실을 글에서 배우 이름을 가린다. 모델에 보내는 글은 이것을 거치지 않는다. */
    static String withoutActorName(String text, ActorProfile profile) {
        return profile == null ? text : ActorNameRedaction.mask(text, profile.name());
    }

    /**
     * 지난 것을 프롬프트에 넣는다.
     *
     * <p><b>없으면 칸 자체를 만들지 않는다</b> — 빈 제목만 남기면 모델이 그 자리를 지어내
     * 채운다. 첫 연습에서는 지금까지와 똑같은 프롬프트가 나가야 한다.
     */
    static String priorContextBlock(PriorContext given) {
        // 맞춤 코칭은 기억 블록에 싣지 않는다 — 코치 성격 자리로 따로 붙는다(SOMA-795).
        PriorContext prior = given == null ? null : given.withoutCoachingProfile();
        if (prior == null || prior.isEmpty()) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        lines.add("## 배우에 대해 지금까지 알고 있는 것");
        lines.add("지난 연습에서 정리된 참고 사항이다. **영상 근거가 아니다** — 이걸로 이번"
                + " 영상의 장면을 말하지 않는다. 배우가 지난번에 한 말이므로 그대로 읊지 않는다.");
        lines.add("이번 영상의 주제에 직접 도움이 될 때만 참고한다. 지난 목표 확인이나 과제 실행"
                + " 확인을 의무 질문으로 만들지 않는다. 지난 기록을 이번 장면의 목표·의도로 확정하지 않는다.");

        if (!prior.memory().isEmpty()) {
            lines.add("");
            MEMORY_LABELS.forEach((name, label) -> {
                String value = prior.memory().get(name);
                if (value != null && !value.isEmpty()) {
                    lines.add("- " + label + ": " + value);
                }
            });
        }

        if (!prior.sceneHistory().isEmpty()) {
            lines.add("");
            lines.add("### 이 장면에서 지금까지");
            prior.sceneHistory().forEach(row -> lines.add("- " + row));
        }

        if (prior.earlierConversation() != null) {
            lines.add("");
            lines.add(prior.fromSamePractice()
                    ? "### 같은 연습에서 지난번에 나눈 이야기"
                    : "### 지난 연습에서 나눈 이야기");
            lines.add(prior.earlierConversation());
        }

        if (!prior.pendingTakes().isEmpty()) {
            lines.add("");
            lines.add("### 지난 연습에서 해보기로 했지만 아직 안 해본 것");
            prior.pendingTakes().forEach(take -> lines.add("- " + take));
            lines.add("해봤는지 이번 대화에서 물어볼 수 있다. 다만 안 했다고 다그치지 않는다.");
        }

        return clip(String.join("\n", lines), PRIOR_CONTEXT_MAX_CHARS) + "\n\n";
    }

    /** 코드포인트 기준으로 세고 자른 뒤 rstrip + 말줄임표. */
    private static String clip(String text, int budget) {
        int length = text.codePointCount(0, text.length());
        if (length <= budget) {
            return text;
        }
        int end = text.offsetByCodePoints(0, Math.max(0, budget - 1));
        return com.acttub.actingapi.platform.web.PythonText.rstrip(text.substring(0, end)) + "…";
    }
}
