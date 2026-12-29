package com.acttub.actingapi.platform.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.persistence.Query;
import jakarta.persistence.Tuple;

/** Hibernate native query 결과를 별칭 기반 {@link Tuple} 목록으로 읽는다. */
public final class NativeTuples {
    private NativeTuples() {
    }

    @SuppressWarnings("unchecked")
    public static List<Tuple> list(Query query) {
        return query.getResultList();
    }

    /** {@code timestamptz} 칸. 비어 있으면 {@code null}. 드라이버와 Hibernate 가 문장에 따라 다른 타입으로 준다. */
    public static Instant instant(Tuple row, String column) {
        return switch (row.get(column)) {
            case null -> null;
            case Instant value -> value;
            case OffsetDateTime value -> value.toInstant();
            case Timestamp value -> value.toInstant();
            case Object value -> throw new IllegalStateException(
                    "unexpected timestamp type for " + column + ": " + value.getClass());
        };
    }
}
