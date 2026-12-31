package com.acttub.actingapi.coaching.analysis;

import com.acttub.actingapi.platform.schema.IntentImpact;
import com.acttub.actingapi.platform.schema.Severity;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "anomalies")
class AnomalyEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(nullable = false)
    UUID summaryId;

    @Column(nullable = false)
    int sortOrder;

    @Column(nullable = false)
    String startTs;

    @Column(nullable = false)
    String endTs;

    @Column(nullable = false)
    String dimension;

    @Column(nullable = false)
    String what;

    @Column(nullable = false)
    String whyOdd;

    @Column(nullable = false)
    String likelyCause;

    @Column(nullable = false)
    String impactOnIntent;

    @Column(nullable = false)
    boolean overlapsKeyMoment;

    @Column(nullable = false)
    boolean onKeyDimension;

    @Convert(converter = IntentImpact.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    IntentImpact intentImpact;

    @Convert(converter = Severity.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    Severity severity;

    @Column(nullable = false)
    String severityReason;

    protected AnomalyEntity() {
    }

    public AnomalyEntity(UUID summaryId, IntentImpact impact, Severity severity) {
        this.summaryId = summaryId;
        this.sortOrder = 0;
        this.startTs = "0";
        this.endTs = "1";
        this.dimension = "d";
        this.what = "w";
        this.whyOdd = "o";
        this.likelyCause = "c";
        this.impactOnIntent = "i";
        this.intentImpact = impact;
        this.severity = severity;
        this.severityReason = "r";
    }
}
