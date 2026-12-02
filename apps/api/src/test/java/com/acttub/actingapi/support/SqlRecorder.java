package com.acttub.actingapi.support;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * 테스트가 Hibernate 가 보낸 SQL 을 보려고 끼우는 기록기. 이 스레드가 보낸 문장만 모아서, 경합 쪽 스레드의 문장은 섞이지 않는다.
 * MockMvc 요청은 같은 스레드에서 돈다.
 *
 * <p>테스트마다 기록기 클래스를 따로 두지 않고 이것 하나를 {@link #PROPERTY} 로 끼운다. 속성 값이 클래스마다 다르면 Spring 테스트
 * 컨텍스트 캐시 키가 갈려 그만큼 컨텍스트가 새로 뜬다(SOMA-1215). 컨텍스트를 같이 쓰므로 테스트는 볼 구간 앞에서 비운다.
 */
public final class SqlRecorder implements StatementInspector {

    /** {@code @SpringBootTest(properties = ...)} 에 넣는 속성. */
    public static final String PROPERTY =
            "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.acttub.actingapi.support.SqlRecorder";

    public static final ThreadLocal<List<String>> STATEMENTS = ThreadLocal.withInitial(ArrayList::new);

    @Override
    public String inspect(String sql) {
        STATEMENTS.get().add(sql);
        return sql;
    }
}
