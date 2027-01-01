package com.acttub.actingapi.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.support.FeatureInventory;
import com.acttub.actingapi.support.JavaInventory;
import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Test;

/**
 * 오류 계약의 드리프트 방어선.
 *
 * <p><b>계약 하네스의 {@code --check-manifest} 를 옮겨 온 것이다</b>(SOMA-403 2단계). 하네스는
 * 파이썬 소스에서 오류 발생 지점을 뽑아 실행 manifest 와 대조하고, <b>연결되지 않은 지점이 하나라도
 * 있으면 실패했다.</b> 그 하네스는 4단계에서 사라졌으므로 <b>지금 이 방어선은 여기 하나뿐이다</b> —
 * 이 표가 느슨해지면 새 오류를 테스트 없이 넣어도 아무도 모르게 된다.
 *
 * <p>표에 없는 {@code new ApiException} 이 생기면 {@link #everySiteInTheSourceIsInTheTable} 이,
 * 사라진 지점이 표에 남아 있으면 {@link #everyRowStillExistsInTheSource} 가, 커버한다고 적어 둔
 * 테스트가 없어지면 {@link #everyNamedTestClassExists} 가 실패한다.
 *
 * <h2>이 검사가 보지 못하는 것</h2>
 *
 * <ul>
 *   <li><b>호출이 빠진 것</b> — {@code AuthenticatedUser.requireUsable} 처럼 한 자리에서 만든
 *       예외를 여러 경로가 부를 때, 한 경로가 부르기를 그만두어도 지점 수는 그대로다. 그래서
 *       경로별 단언이 따로 필요하다({@code AccountStatusContractIT} 가 그 이유를 적어 두었다).
 *   <li><b>같은 예외를 만드는 헬퍼</b> — {@code ProfileService.require()} 는 소스에
 *       {@code new} 가 하나지만 그것을 부르는 연산은 셋이다.
 *   <li><b>422 검증 오류</b> — {@code ApiValidationException} 과 Bean Validation 메시지는
 *       상수가 어노테이션 기본값이나 호출 인자 안에 흩어져 있어 표로 세지 않는다. 지키는 것은
 *       {@code ValidationErrorContractIT}(형상 + 실물 {@code value must not be blank}) ·
 *       {@code AccountProfileIT}({@code name …}) 다.
 * </ul>
 *
 * <p>표는 {@code new ApiException} 과, {@code ApiErrorAdvice} 가 예외를 거치지 않고 응답을 직접
 * 만드는 {@code return body(…)} 를 함께 센다. 후자를 빼면 <b>503 {@code storage_not_configured}
 * 가 검사 밖에 남는다</b> — 그 자리는 스토리지가 없는 기동에서만 드러나 평소에는 보이지 않는다.
 */
class ErrorContractInventoryTest {

    private static final String PACKAGE_PREFIX = "com.acttub.actingapi.";

    /** 예외를 거치지 않고 응답을 직접 만드는 유일한 자리. */
    private static final String ADVICE = "platform.web.ApiErrorAdvice";

    /** 팩토리 안의 위임 생성은 호출 자리가 아니므로 한 번 더 세지 않는다. */
    private static final String API_EXCEPTION = "platform.web.ApiException";

    /** detail 이 리터럴이 아닌 지점(예: {@code exception.getMessage()})의 표기. */
    private static final String DYNAMIC = "<동적>";

    /** 상태코드가 리터럴이 아닌 지점(예: {@code error.getStatusCode().value()})의 표기. */
    private static final String DYNAMIC_STATUS = "<동적 상태>";

    private record Coverage(int occurrences, String testClass, String exclusion) {
    }

    /**
     * 지점 → 그것을 지키는 테스트. 키는 {@code 소유 클래스|상태코드|detail} 이고, 값의
     * {@code occurrences} 는 <b>그 클래스가 그 예외를 직접 만드는 횟수</b>다.
     *
     * <p>📌 <b>횟수를 세는 이유</b> — 한 연산이 던지던 것을 둘이 던지게 되면 뜻이 갈린다. 실제로
     * 이관 중에 500 이던 자리가 404 로 바뀐 사고가 둘 있었고, 그때 응답 diff 는 0 이었다.
     */
    private static final Map<String, Coverage> EXPECTED = expected();

    private static Map<String, Coverage> expected() {
        Map<String, Coverage> table = new LinkedHashMap<>();
        FeatureInventory.read("error-contracts.txt").forEach((feature, rows) -> {
            String prefix = feature.replace('/', '.') + ".";
            for (String row : rows) {
                String[] parts = row.split(" \\| ", 3);
                if (parts.length != 3 || !parts[0].startsWith(prefix)) {
                    throw new AssertionError(feature + "의 오류 지점, 횟수, 시험을 적는다. " + row);
                }
                int count = Integer.parseInt(parts[1]);
                String target = parts[2];
                Coverage coverage = target.startsWith("제외: ")
                        ? new Coverage(count, null, target.substring("제외: ".length()))
                        : new Coverage(count, target, null);
                if (table.put(parts[0], coverage) != null) {
                    throw new AssertionError("오류 지점이 두 번 나왔다. " + parts[0]);
                }
            }
        });
        return Map.copyOf(table);
    }

    @Test
    void everySiteInTheSourceIsInTheTable() {
        Map<String, Integer> actual = scanSourceTree();

        List<String> unlisted = actual.keySet().stream()
                .filter(site -> !EXPECTED.containsKey(site))
                .sorted()
                .toList();
        assertThat(unlisted)
                .as("표에 없는 오류 지점이다. 이 응답을 단언하는 테스트를 만들고 표에 적어라")
                .isEmpty();

        List<String> miscounted = actual.entrySet().stream()
                .filter(found -> EXPECTED.get(found.getKey()).occurrences()
                        != found.getValue())
                .map(found -> "%s: 표 %d 회 · 실제 %d 회".formatted(
                        found.getKey(),
                        EXPECTED.get(found.getKey()).occurrences(),
                        found.getValue()))
                .sorted()
                .toList();
        assertThat(miscounted)
                .as("한 연산이 던지던 것을 둘이 던지면 뜻이 갈린다. 늘어난 자리를 확인하고 표를 고쳐라")
                .isEmpty();
    }

    @Test
    void everyRowStillExistsInTheSource() {
        Map<String, Integer> actual = scanSourceTree();

        assertThat(EXPECTED.keySet().stream().filter(site -> !actual.containsKey(site)).sorted())
                .as("소스에서 사라진 지점이 표에 남아 있다. 그 계약이 정말 없어진 것인지 보고 지워라")
                .isEmpty();
    }

    @Test
    void everyNamedTestClassExists() throws Exception {
        for (Map.Entry<String, Coverage> row : EXPECTED.entrySet()) {
            String testClass = row.getValue().testClass();
            if (testClass == null) {
                assertThat(row.getValue().exclusion())
                        .as("%s 는 커버도 제외 사유도 없다", row.getKey())
                        .isNotBlank();
                continue;
            }
            assertThat(Class.forName(PACKAGE_PREFIX + testClass))
                    .as("%s 가 가리키는 테스트", row.getKey())
                    .isNotNull();
        }
    }

    /**
     * 검사기 자신을 반증한다.
     *
     * <p><b>통과할 수 있는 검사는 통과하지 못하는 경우도 보여야 판정으로 쓸 수 있다.</b> 스캐너가
     * 아무것도 못 찾는 상태여도 위의 셋은 전부 초록이므로(표에 없는 것 0 · 사라진 것은 잡히지만
     * 그건 다른 실패다), 여기서 <b>실제로 일어날 형태의 소스</b>를 주어 무엇을 잡고 무엇을 흘리는지
     * 못박는다.
     */
    @Test
    void theScannerReadsTheFormsThatActuallyOccur() {
        String source = """
                class Sample {
                    // 주석 안의 new ApiException(999, "주석") 은 세지 않는다
                    /* 블록 주석의 new ApiException(998, "블록") 도 마찬가지 */
                    void one() {
                        throw new ApiException(404, "post_not_found");
                    }
                    void two() {
                        throw new ApiException(
                                409,
                                "request is still processing",
                                Map.of("X-Request-Id", requestId.toString()));
                    }
                    void three() { throw new ApiException(502, exception.getMessage()); }
                    void four() { throw new ApiException(400, "괄호 ) 와 쉼표 , 가 든 문구"); }
                    void five() { throw ApiException.external(502, exception.getMessage(), exception); }
                    void refused() { refuseIf(count(1, 2) > 0, 409, "no_subscription"); refuseIf(late, 409, reason()); }
                    void six() { throw ApiException.unexpected(503, "provider_not_configured", exception); }
                    String seven = \"""
                            텍스트 블록 안의 new ApiException(997, "블록문자열")
                            \""";
                    Object eight(int status, String detail) { return body(status, detail); }
                    Object nine(ErrorResponse error) {
                        return body(error.getStatusCode().value(), "internal_server_error");
                    }
                }
                """;

        var sample = JavaInventory.sample(source);
        assertThat(sites(sample, false)).containsExactlyInAnyOrder(
                "404|post_not_found",
                "409|request is still processing",
                "502|" + DYNAMIC,
                "502|" + DYNAMIC,
                "503|provider_not_configured",
                "409|no_subscription",
                "409|" + DYNAMIC,
                "400|괄호 ) 와 쉼표 , 가 든 문구");
        assertThat(sites(sample, true)).containsExactlyInAnyOrder(
                DYNAMIC_STATUS + "|" + DYNAMIC,
                DYNAMIC_STATUS + "|internal_server_error");
    }

    /** 소스 전체를 훑어 {@code 소유 클래스|상태|detail} → 횟수를 만든다. */
    private static Map<String, Integer> scanSourceTree() {
        Map<String, Integer> found = new LinkedHashMap<>();
        MainSources.javaFiles().forEach((relative, path) -> {
            String owner = relative
                    .replace(".java", "")
                    .replace(java.io.File.separatorChar, '.')
                    .replace(PACKAGE_PREFIX, "");
            var source = JavaInventory.of(path);
            if (!API_EXCEPTION.equals(owner)) {
                for (String site : sites(source, false)) {
                    found.merge(owner + "|" + site, 1, Integer::sum);
                }
            }
            // advice 는 예외를 거치지 않고 응답을 직접 만든다. 마커를 파일 하나로 한정하는
            // 이유는 `body(` 가 흔한 이름이라 다른 곳에서 오탐이 되기 때문이다.
            if (ADVICE.equals(owner)) {
                for (String site : sites(source, true)) {
                    found.merge(owner + "|" + site, 1, Integer::sum);
                }
            }
        });
        return found;
    }

    private static List<String> sites(JavaInventory source, boolean body) {
        return source.errors().stream().filter(site -> site.body() == body)
                .map(site -> site.status() + "|" + site.detail()).toList();
    }
}
