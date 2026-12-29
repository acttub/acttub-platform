package com.acttub.actingapi.content.audition;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code audition_postings}(V36) — 공개 출처에서 모은 오디션 공고의 사실 항목.
 *
 * <p>{@code (source, source_ref)} 가 한 공고이고 저장소는 그 둘을 대상으로 한 HQL upsert 로만 넣고 고친다. PK 는 DB 가 매기는
 * {@code bigint} identity({@code GENERATED ALWAYS})라 넣는 문장에 싣지 않는다. 출처·분야 값은 DB 의 CHECK 와
 * {@code AuditionRules} 가 지킨다.
 */
@Entity
@Table(name = "audition_postings")
class AuditionPostingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false)
    private String source;

    @Column(nullable = false)
    private String sourceRef;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String category;

    private String payText;

    private LocalDate applyStart;

    private LocalDate applyEnd;

    private String statusText;

    @Column(nullable = false)
    private LocalDate postedOn;

    @Column(nullable = false)
    private String sourceUrl;

    @Column(nullable = false)
    private Instant firstSeenAt;

    @Column(nullable = false)
    private Instant lastSeenAt;

    protected AuditionPostingEntity() { }
}
