package com.acttub.actingapi.coaching.coach.app;

import java.util.List;
import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Python {@code acting_agent.schema.CoachSession}과 저장에 필요한 소유권 문맥. */
public record CoachSessionSnapshot(
        UUID sessionId,
        UUID practiceSessionId,
        UUID userId,
        JsonNode observationPack,
        String situation,
        String characterContext,
        String goal,
        int durationMs,
        String blockageKind,
        String subBranch,
        String blockageDetail,
        String status,
        String closeReason,
        List<CoachTurnSnapshot> turns,
        PriorContext prior,
        String experienceVersion,
        long stateRevision,
        JsonNode coachingState,
        // 배우가 저장한 완성된 프로필. 없으면 null — 그때 모델 입력은 프로필이 없던 때와 같다.
        // prior 와 같이 턴마다 새로 읽어 싣는 입력이고 저장하지 않는다.
        ActorProfile actorProfile,
        // 코칭 세션 목적(evaluate·stuck·character, SOMA-719). 목적 없이 시작한 회차는 null 이고 코치는 지금 그대로다.
        String sessionPurpose,
        // 이번 답에 걸리는 무료 코치 응답 상한(시작 응답 포함, SOMA-1131). 없으면 0. 답마다 새로 읽어 싣고 저장하지 않는다.
        int freeReplyCap) {

    public CoachSessionSnapshot {
        turns = List.copyOf(turns);
        prior = prior == null ? PriorContext.EMPTY : prior;
    }

    /** 저장된 대화. 무료 상한은 답을 쓸 때 싣는다. */
    public CoachSessionSnapshot(UUID sessionId, UUID practiceSessionId, UUID userId, JsonNode observationPack,
            String situation, String characterContext, String goal, int durationMs, String blockageKind,
            String subBranch, String blockageDetail, String status, String closeReason, List<CoachTurnSnapshot> turns,
            PriorContext prior, String experienceVersion, long stateRevision, JsonNode coachingState,
            ActorProfile actorProfile, String sessionPurpose) {
        this(sessionId, practiceSessionId, userId, observationPack, situation, characterContext, goal, durationMs,
                blockageKind, subBranch, blockageDetail, status, closeReason, turns, prior, experienceVersion,
                stateRevision, coachingState, actorProfile, sessionPurpose, 0);
    }

    /** 세션 목적이 없던 때의 모양. 목적 없는 회차와 옛 시험이 쓴다. */
    public CoachSessionSnapshot(UUID sessionId, UUID practiceSessionId, UUID userId, JsonNode observationPack,
            String situation, String characterContext, String goal, int durationMs, String blockageKind,
            String subBranch, String blockageDetail, String status, String closeReason, List<CoachTurnSnapshot> turns,
            PriorContext prior, String experienceVersion, long stateRevision, JsonNode coachingState,
            ActorProfile actorProfile) {
        this(sessionId, practiceSessionId, userId, observationPack, situation, characterContext, goal, durationMs,
                blockageKind, subBranch, blockageDetail, status, closeReason, turns, prior, experienceVersion,
                stateRevision, coachingState, actorProfile, null);
    }

    /**
     * 모델에 넘길 지난 것. 완성된 프로필이 있으면 기억의 성별·나이를 뺀다 — 문자열 프롬프트와 구조화
     * 입력이 같은 것을 본다.
     */
    public PriorContext priorForModel() {
        return actorProfile == null ? prior : prior.withoutDemographics();
    }

    public CoachSessionSnapshot withCoachingState(String version, long revision,
            JsonNode state, String newStatus, String reason) {
        return new CoachSessionSnapshot(sessionId, practiceSessionId, userId,
                observationPack, situation, characterContext, goal, durationMs, blockageKind,
                subBranch, blockageDetail, newStatus, reason, turns, prior, version, revision, state, actorProfile, sessionPurpose, freeReplyCap);
    }

    public CoachSessionSnapshot withPrior(PriorContext newPrior) {
        return new CoachSessionSnapshot(
                sessionId, practiceSessionId, userId, observationPack, situation,
                characterContext, goal, durationMs, blockageKind, subBranch, blockageDetail,
                status, closeReason, turns, newPrior, experienceVersion, stateRevision, coachingState, actorProfile, sessionPurpose, freeReplyCap);
    }

    public CoachSessionSnapshot withActorProfile(ActorProfile newProfile) {
        return new CoachSessionSnapshot(
                sessionId, practiceSessionId, userId, observationPack, situation,
                characterContext, goal, durationMs, blockageKind, subBranch, blockageDetail,
                status, closeReason, turns, prior, experienceVersion, stateRevision, coachingState, newProfile, sessionPurpose, freeReplyCap);
    }

    public CoachSessionSnapshot withTurns(List<CoachTurnSnapshot> newTurns) {
        return new CoachSessionSnapshot(
                sessionId, practiceSessionId, userId, observationPack, situation,
                characterContext, goal, durationMs, blockageKind, subBranch, blockageDetail,
                status, closeReason, newTurns, prior, experienceVersion, stateRevision, coachingState, actorProfile, sessionPurpose, freeReplyCap);
    }

    public CoachSessionSnapshot withFreeReplyCap(int cap) {
        return new CoachSessionSnapshot(
                sessionId, practiceSessionId, userId, observationPack, situation,
                characterContext, goal, durationMs, blockageKind, subBranch, blockageDetail,
                status, closeReason, turns, prior, experienceVersion, stateRevision, coachingState, actorProfile, sessionPurpose, cap);
    }
}
