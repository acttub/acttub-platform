package com.acttub.actingapi.coaching.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.IntentImpact;
import com.acttub.actingapi.platform.schema.Severity;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 공통 매핑 시험에서 이 기능의 엔티티를 실제 저장 경로로 넣는다. */
public final class AnalysisFixtures {
    private AnalysisFixtures() { }

    public static void saveTranscriptAndSummary(EntityManager manager, UUID practiceId, UUID summaryId,
            JsonNode object, JsonNode array) {
        new SimpleJpaRepository<TranscriptEntity, UUID>(TranscriptEntity.class, manager)
                .save(new TranscriptEntity(UUID.randomUUID(), practiceId, 0, "text"));
        new SimpleJpaRepository<SummaryEntity, UUID>(SummaryEntity.class, manager)
                .save(new SummaryEntity(summaryId, practiceId, "model", object, array, array));
    }

    public static void persistAnomaly(EntityManager manager, UUID summaryId) {
        manager.persist(new AnomalyEntity(summaryId, IntentImpact.REVERSAL, Severity.HIGH));
    }

    public static void saveAnalysis(EntityManager manager, UUID practiceId, JsonNode object) {
        new SimpleJpaRepository<AnalysisEntity, UUID>(AnalysisEntity.class, manager)
                .save(new AnalysisEntity(UUID.randomUUID(), practiceId, "legacy", "ready", "model", object,
                        Instant.now(), Instant.now()));
    }

    public static void persistSummary(EntityManager manager, UUID id, UUID practiceId) {
        manager.persist(new SummaryEntity(id, practiceId, "m",
                JsonNodeFactory.instance.objectNode().put("scene_summary", "장면"),
                JsonNodeFactory.instance.arrayNode().add("관찰"), JsonNodeFactory.instance.arrayNode()));
    }

    public static void assertSummary(EntityManager manager, UUID id) {
        SummaryEntity summary = manager.find(SummaryEntity.class, id);
        assertThat(summary.raw).isEqualTo(JsonNodeFactory.instance.objectNode().put("scene_summary", "장면"));
        assertThat(summary.observationsJson).isEqualTo(JsonNodeFactory.instance.arrayNode().add("관찰"));
    }
}
