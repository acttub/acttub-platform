package com.acttub.actingapi.coaching.coach.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.CoachPersonas;
import com.acttub.actingapi.coaching.coach.app.CoachSessionSnapshot;
import com.acttub.actingapi.coaching.coach.app.PriorContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 자문위원 배정을 실제 사용자 행과 서버 폴더 모양의 시험 폴더로 본다. */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ACTTUB_ADVISORS_DIR=src/test/resources/admin/advisor-files"})
class AdvisorCoachPersonasIT {

    @Autowired JdbcTemplate jdbc;
    @Autowired CoachPersonas personas;

    UUID user(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active',?)", id, email);
        return id;
    }

    static CoachSessionSnapshot session(UUID user) {
        return new CoachSessionSnapshot(UUID.randomUUID(), UUID.randomUUID(), user, null, "", "", "", 8000, "그 외", "그 외", "",
                "open", "", List.of(), PriorContext.EMPTY, "three_layers_v1", 0, null, null);
    }

    @Test void anAccountWithoutEmailIsAnOrdinaryActor() {
        assertThat(personas.assign(session(user(null)))).isEmpty();
    }

    @Test void onlyAdvisorAccountsGetAPersona() {
        assertThat(personas.assign(session(user(" Advisor@Example.com ")))).isEqualTo("advisor-1");
        assertThat(personas.text("advisor-1", true)).get().asString().startsWith("[길이] 100");
        assertThat(personas.text("advisor-1", false)).as("영어 글은 없을 수 있다").isEmpty();
        assertThat(personas.assign(session(user("actor-" + UUID.randomUUID() + "@example.com")))).isEmpty();
        assertThat(personas.assign(session(null))).isEmpty();
        assertThat(personas.assign(session(UUID.randomUUID()))).as("없는 사용자").isEmpty();
    }
}
