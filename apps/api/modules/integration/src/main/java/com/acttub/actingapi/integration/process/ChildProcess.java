package com.acttub.actingapi.integration.process;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 서버가 띄우는 다른 프로그램(ffmpeg·ffprobe·tesseract, 문서를 읽는 자식 자바). 올라온 파일을 읽는 프로그램이라 서버의 환경 변수를 넘기지 않는다. */
public final class ChildProcess {
    /** 자식 프로세스가 받는 환경 변수. 나머지(키·비밀번호)는 넘기지 않는다. */
    private static final Set<String> ENVIRONMENT = Set.of("PATH", "LANG", "LC_ALL");
    private static final Pattern PATH_SEPARATOR = Pattern.compile(Pattern.quote(File.pathSeparator));

    private ChildProcess() {
    }

    /**
     * 다른 프로그램을 띄운다. 서버의 환경 변수는 넘기지 않고 오류 글은 버린다. 컨테이너의 메모리가 모자라면 서버보다 먼저 꺼진다.
     *
     * @param output 표준 출력을 받을 곳
     */
    public static Process start(List<String> command, ProcessBuilder.Redirect output) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectOutput(output).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().keySet().retainAll(ENVIRONMENT);
        // tesseract 는 두지 않으면 프로세스 하나가 CPU 를 모두 잡는다. 하나로 재도 쪽마다 2초 안이다.
        builder.environment().put("OMP_THREAD_LIMIT", "1");
        Process process = builder.start();
        killFirst(process);
        return process;
    }

    /** 리눅스가 메모리를 비울 때 이 프로세스부터 끄게 한다. */
    private static void killFirst(Process process) {
        try {
            Files.writeString(Path.of("/proc", String.valueOf(process.pid()), "oom_score_adj"), "1000", StandardOpenOption.WRITE);
        } catch (IOException ignored) {
            // 맥에는 이 파일이 없다. 리눅스에서는 이미 끝난 프로세스다.
        }
    }

    /** PATH 에 있는 실행 파일의 경로. 없으면 {@code null}. */
    public static String find(String command) {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String directory : PATH_SEPARATOR.split(path)) {
            Path candidate = Path.of(directory, command);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return candidate.toString();
            }
        }
        return null;
    }
}
