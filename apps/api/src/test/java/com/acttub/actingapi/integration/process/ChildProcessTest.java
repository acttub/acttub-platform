package com.acttub.actingapi.integration.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Test;

/** 다른 프로그램을 띄우는 자리의 약속 — 한 곳에서 띄우고, 서버의 환경 변수를 넘기지 않고, 메모리가 모자라면 서버보다 먼저 꺼진다. */
class ChildProcessTest {
    @Test
    void theChildProcessDoesNotReceiveTheServersEnvironment() throws Exception {
        assertThat(System.getenv()).as("시험 환경에 넘기지 않을 변수가 있다").containsKey("HOME");

        Process process = ChildProcess.start(List.of("env"), ProcessBuilder.Redirect.PIPE);
        String environment = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).isZero();
        assertThat(environment.lines().map(line -> line.substring(0, line.indexOf('='))))
                .contains("PATH").isSubsetOf("PATH", "LANG", "LC_ALL", "OMP_THREAD_LIMIT");
    }

    /** 자식이 메모리를 다 써도 서버는 산다. 리눅스에서만 본다(CI). */
    @Test
    void theChildProcessIsKilledBeforeTheServerWhenMemoryRunsOut() throws Exception {
        assumeTrue(Files.exists(Path.of("/proc/self/oom_score_adj")), "리눅스가 아니다");

        // 띄운 뒤에 값을 적으므로 한 줄을 받을 때까지 기다렸다 읽는다.
        Process process = ChildProcess.start(List.of("sh", "-c", "read line; cat /proc/self/oom_score_adj"),
                ProcessBuilder.Redirect.PIPE);
        process.getOutputStream().write('\n');
        process.getOutputStream().close();

        assertThat(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip()).isEqualTo("1000");
    }

    /** 새 자리가 환경 변수를 넘기거나 메모리가 모자랄 때 서버보다 늦게 꺼지게 띄우지 않게 한다. */
    @Test
    void processesAreStartedInOnePlace() throws IOException {
        Set<String> starters = new TreeSet<>();
        for (Map.Entry<String, Path> file : MainSources.appFiles().entrySet()) {
            if (Files.readString(file.getValue()).contains("new ProcessBuilder(")) starters.add(file.getKey());
        }
        assertThat(starters).containsExactly("integration/process/ChildProcess.java");
    }
}
