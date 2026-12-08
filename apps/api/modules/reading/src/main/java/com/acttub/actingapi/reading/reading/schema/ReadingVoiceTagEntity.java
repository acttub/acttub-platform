package com.acttub.actingapi.reading.reading.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code reading_voice_tags} — 「장면에 맞게」 말투로 텍스트 모델이 만든 줄마다의 연기 지시 태그(reading.cloud-voice, SOMA-1231).
 * {@code text_hash} 는 태그를 만든 때의 줄 글이라 줄을 고치면 맞지 않아 다시 만든다. 넣기는 저장소의 HQL upsert 다.
 */
@Entity
@Table(name = "reading_voice_tags")
public class ReadingVoiceTagEntity {
    @Id
    @Column(name = "line_id")
    private UUID lineId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "text_hash", nullable = false, columnDefinition = "char(64)")
    private String textHash;

    @Column(name = "tag", nullable = false)
    private String tag;

    @Column(name = "model", nullable = false)
    private String model;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ReadingVoiceTagEntity() {
    }
}
