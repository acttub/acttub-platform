package com.acttub.actingapi.coaching;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.ActingApiApplication;
import com.acttub.actingapi.coaching.analysis.app.AnalysisContext;
import com.acttub.actingapi.coaching.analysis.app.AnalysisProcessor;
import com.acttub.actingapi.coaching.analysis.app.AnalysisResult;
import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.support.PostgresContainerSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 배포로 꺼지는 서버의 분석·기억 워커가 집은 작업을 대기로 돌려주는지 <b>실제 애플리케이션을 띄우고 닫아</b> 본다(SOMA-1332).
 *
 * <p>격리 컨텍스트로는 보지 못한다. 반납은 Spring 이 빈을 닫는 차례 안에서 일어나고 그때 DB 연결 풀이 아직 열려 있어야 하는데, 그
 * 차례는 전체 부팅에서만 실제와 같다. 서버 A 가 두 작업을 집은 채 닫히면 장부를 읽고, 같은 DB 로 서버 B 를 띄워 lease(분석 30분,
 * 기억 5분)를 기다리지 않고 바로 다시 집는지 본다. 모델 호출은 가짜가 막고 있다가 인터럽트되면 실제 클라이언트처럼 예외를 낸다.
 */
class WorkerShutdownReleaseIT {

    @Test
    @DisplayName("배포로 꺼지는 서버가 집고 있던 분석·기억 작업은 시도 수 그대로 pending 으로 돌아가고, 다음 서버가 lease 를 기다리지 않고 바로 집는다")
    void jobsHeldByAStoppingServerGoBackToPendingAndTheNextServerTakesThemAtOnce() throws Exception {
        String database = PostgresContainerSupport.createDatabaseName("worker_shutdown_it");
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                PostgresContainerSupport.jdbcUrlFor(database),
                PostgresContainerSupport.POSTGRES.getUsername(),
                PostgresContainerSupport.POSTGRES.getPassword()));

        Stubs first = new Stubs();
        try {
            try (ConfigurableApplicationContext serverA = boot(database, first)) {
                seed(jdbc);
                assertThat(first.started.await(60, TimeUnit.SECONDS)).as("두 워커가 작업을 집고 모델을 부른다").isTrue();
                assertThat(jobs(jdbc)).containsOnly(
                        Map.entry("analyze", "running/1"), Map.entry("memory_update", "running/1"));
            }
            assertThat(jobs(jdbc)).as("꺼진 서버가 집고 있던 작업").containsOnly(
                    Map.entry("analyze", "pending/1/shutdown"), Map.entry("memory_update", "pending/1/shutdown"));
        } finally {
            first.finish.countDown();
        }

        Stubs next = new Stubs();
        try {
            try (ConfigurableApplicationContext serverB = boot(database, next)) {
                assertThat(next.started.await(60, TimeUnit.SECONDS)).as("다음 서버가 lease 를 기다리지 않고 집는다").isTrue();
                assertThat(jobs(jdbc)).containsOnly(
                        Map.entry("analyze", "running/2"), Map.entry("memory_update", "running/2"));
            }
            assertThat(jobs(jdbc)).containsOnly(
                    Map.entry("analyze", "pending/2/shutdown"), Map.entry("memory_update", "pending/2/shutdown"));
        } finally {
            next.finish.countDown();
        }
    }

    /** 종류마다 상태/시도 수, 대기면 그 사유까지. lease 가 남아 있으면 대기가 아니다. */
    private static Map<String, String> jobs(JdbcTemplate jdbc) {
        Map<String, String> jobs = new TreeMap<>();
        jdbc.query("SELECT kind,status,attempt_count,failure_reason,lease_token FROM ai_jobs", row -> {
            String status = row.getString("status") + "/" + row.getInt("attempt_count");
            if ("pending".equals(row.getString("status"))) {
                status += "/" + row.getString("failure_reason") + (row.getObject("lease_token") == null ? "" : "/leased");
            }
            jobs.put(row.getString("kind"), status);
        });
        return jobs;
    }

    /** 회원 하나의 신형 회차에 분석 작업과 기억 갱신 작업을 하나씩 넣는다. 영상은 가짜 저장소에 있다. */
    private static void seed(JdbcTemplate jdbc) {
        UUID user = UUID.randomUUID();
        UUID video = UUID.randomUUID();
        UUID practice = UUID.randomUUID();
        var now = Instant.now().atOffset(ZoneOffset.UTC);
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,0)
                """, video, user, "videos/" + video + ".mp4");
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'analyzing','three_layers_v1','그 외','그 외')
                """, practice, user, video, practice);
        jdbc.update("""
                INSERT INTO ai_jobs(id,user_id,kind,target_id,request_id,request_fingerprint,status,created_at)
                VALUES (?,?,'analyze',?,?,?,'pending',?)
                """, UUID.randomUUID(), user, practice, UUID.randomUUID(), "f".repeat(64), now);
        jdbc.update("""
                INSERT INTO ai_jobs(id,user_id,kind,target_id,request_id,request_fingerprint,status,memory_epoch,created_at)
                SELECT ?,id,'memory_update',?,?,?,'pending',memory_epoch,? FROM users WHERE id=?
                """, UUID.randomUUID(), practice, UUID.randomUUID(), "m".repeat(64), now, user);
    }

    /**
     * 배포에서처럼 워커를 켠 서버. 테스트 공통 설정이 워커를 끄므로 명령행 인자로 켠다(기본 속성은 설정 파일보다 약하다). 모델·저장소
     * 자리에는 가짜를 우선 빈으로 넣는다.
     */
    private static ConfigurableApplicationContext boot(String database, Stubs stubs) {
        return new SpringApplicationBuilder(ActingApiApplication.class)
                .initializers(context -> {
                    GenericApplicationContext registry = (GenericApplicationContext) context;
                    registry.registerBean(AnalysisProcessor.class, () -> stubs::analyze, bean -> bean.setPrimary(true));
                    registry.registerBean(TextGenerator.class, () -> stubs::generate, bean -> bean.setPrimary(true));
                    registry.registerBean(ObjectStorage.class, FakeStorage::new, bean -> bean.setPrimary(true));
                })
                .run("--DATABASE_URL=" + PostgresContainerSupport.deployStyleUrl(database),
                        "--JWT_SECRET=test-secret",
                        "--server.port=0",
                        "--ANALYSIS_WORKER_ENABLED=true",
                        "--ANALYSIS_WORKER_POLL_INTERVAL_SEC=0.2",
                        "--ANALYSIS_WORKER_DRAIN_SEC=1");
    }

    /** 모델 호출 자리. 작업을 집었다고 알린 뒤 끝날 때까지 막고, 인터럽트되면 실제 클라이언트처럼 표시를 되살리고 예외로 감싼다. */
    static final class Stubs {
        final CountDownLatch started = new CountDownLatch(2);
        final CountDownLatch finish = new CountDownLatch(1);

        AnalysisResult analyze(Path video, AnalysisContext context) {
            block();
            throw new IllegalStateException("analysis stub never answers");
        }

        GeneratedText generate(String system, String input) {
            block();
            throw new IllegalStateException("memory stub never answers");
        }

        private void block() {
            started.countDown();
            try {
                finish.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("model call was interrupted", interrupted);
            }
        }
    }

    /** 무엇이든 내려받았다고 답하는 저장소. 검증값이 없는 영상이라 워커가 견주지 않는다. */
    static final class FakeStorage implements ObjectStorage {
        @Override
        public String presignUpload(String objectKey, String mimeType, long sizeBytes, int expiresInSeconds) {
            return "https://storage.test/put/" + objectKey;
        }

        @Override
        public String presignPlayback(String objectKey, int expiresInSeconds) {
            return "https://storage.test/get/" + objectKey;
        }

        @Override
        public StoredObjectMetadata head(String objectKey) {
            return new StoredObjectMetadata(1000L, "video/mp4", "etag");
        }

        @Override
        public StoredObjectMetadata downloadToPath(String objectKey, Path destination) {
            return new StoredObjectMetadata(1000L, "video/mp4", "etag");
        }

        @Override
        public void upload(String objectKey, String mimeType, Path source) {
        }

        @Override
        public void delete(String objectKey) {
        }
    }
}
