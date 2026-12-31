package com.acttub.actingapi.integration.document;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.apache.commons.logging.LogFactory;
import org.apache.fontbox.FontBoxFont;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;

import com.acttub.actingapi.integration.process.ChildProcess;

import kr.dogfoot.hwplib.object.HWPFile;

/**
 * 문서를 읽는 자식 자바. 문서를 읽는 라이브러리는 작은 파일로도 메모리를 끝없이 쓰게 만들 수 있고, 서버는 메모리가 바닥나면 꺼진다. 그래서
 * 메모리 상한이 있는 자식이 읽고, 넘치면 자식만 꺼져 그 파일만 읽지 못한다.
 */
final class DocumentProcess {
    /** 부르는 쪽이 끊지 않아도 자식이 남지 않게 하는 상한. */
    private static final Duration TIMEOUT = Duration.ofSeconds(45);
    /** 끈 프로세스가 사라지기를 기다리는 상한. 보통은 바로 사라진다. */
    private static final Duration STOP_WAIT = Duration.ofSeconds(5);
    /** 자식의 힙 상한(MB). 가장 많이 쓰는 정상 문서(4,000만 픽셀 컬러 그림이 든 PDF)가 읽히는 값이다. 읽기는 서버 전체에서 한 번에 하나라 자식도 하나다. */
    private static final int HEAP_MB = 768;
    /** 힙 밖의 메모리도 상한을 둔다. 짧게 사는 프로세스라 빨리 뜨는 쪽(직렬 GC, 1단계 컴파일)을 고른다. */
    private static final List<String> OPTIONS = List.of("-XX:MaxDirectMemorySize=64m", "-XX:MaxMetaspaceSize=96m",
            "-XX:ReservedCodeCacheSize=48m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:+ExitOnOutOfMemoryError",
            "-XX:-UsePerfData", "-XX:-CreateCoredumpOnCrash", "-Djava.awt.headless=true",
            "-Dorg.apache.commons.logging.Log=org.apache.commons.logging.impl.NoOpLog");
    /** 자기 상한을 다 써 꺼진 자식({@code ExitOnOutOfMemoryError}). 컨테이너의 메모리가 모자라 리눅스가 끄면 137 이다. */
    private static final int OUT_OF_MEMORY = 3;

    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    /** 자식의 임시 폴더는 파일마다 지우므로, 글꼴 목록은 서버가 쓰던 자리에 둬야 매번 다시 만들지 않는다. */
    private static final String FONT_CACHE = System.getProperty(
            Files.isWritable(Path.of(System.getProperty("user.home"))) ? "user.home" : "java.io.tmpdir");
    private static final String CLASS_PATH = classPath();

    private DocumentProcess() {
    }

    /** 이 클래스를 불러오며 {@link #CLASS_PATH} 를 채운다. */
    static void prepare() {
    }

    /**
     * @param reader 자식의 메인 클래스. 인자로 파일, 글자 한도, 결과를 적을 파일을 받는다.
     * @return 자식이 적은 결과
     */
    static String run(Class<?> reader, Path file, int maxCodePoints) throws IOException, Failed {
        return run(reader, file, maxCodePoints, HEAP_MB);
    }

    static String run(Class<?> reader, Path file, int maxCodePoints, int heapMb) throws IOException, Failed {
        Path work = Files.createTempDirectory("document-");
        Process process = null;
        try {
            Path result = work.resolve("result");
            List<String> command = new ArrayList<>(List.of(JAVA, "-Xmx" + heapMb + "m"));
            command.addAll(OPTIONS);
            command.addAll(List.of("-Djava.io.tmpdir=" + work, "-XX:ErrorFile=" + work.resolve("crash.log"),
                    "-Dpdfbox.fontcache=" + FONT_CACHE, "-cp", CLASS_PATH,
                    reader.getName(), file.toString(), String.valueOf(maxCodePoints), result.toString()));
            process = ChildProcess.start(command, ProcessBuilder.Redirect.DISCARD);
            if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) throw new Failed("timeout");
            int exit = process.exitValue();
            if (exit != 0) throw new Failed(exit == OUT_OF_MEMORY ? "too_large" : "reader_exit_" + exit);
            // 글자 하나는 UTF-8 로 4바이트까지다. 나머지는 결과의 종류나 까닭이다.
            if (Files.size(result) > 4L * maxCodePoints + 1024) throw new Failed("too_large");
            return Files.readString(result);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Failed("interrupted");
        } finally {
            if (process != null) stop(process);
            delete(work);
        }
    }

    /** 자식이 결과를 내지 못하고 끝났다. 글은 그 까닭이다. */
    static final class Failed extends Exception {
        Failed(String cause) {
            super(cause);
        }
    }

    /**
     * 글자 인식(tesseract)은 자식의 자식이라, 자식이 살아 있을 때 찾아 함께 끈다. 폴더를 지우는 사이에 파일을 더 쓰지 않게 다 꺼질 때까지
     * 기다린다. 끊긴 스레드에서도 부르므로 끊김에 깨지 않는 {@code join} 으로 기다린다.
     */
    private static void stop(Process process) {
        List<ProcessHandle> running = Stream.concat(process.descendants(), Stream.of(process.toHandle())).toList();
        running.forEach(ProcessHandle::destroyForcibly);
        for (ProcessHandle one : running) one.onExit().completeOnTimeout(one, STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    private static void delete(Path folder) {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException | UncheckedIOException ignored) {
            // 임시 디렉터리의 파일이라 남아도 OS 가 치운다.
        }
    }

    /** 문서를 읽는 데 쓰는 jar 만 준다. 서버의 것을 다 주면 자식이 늦게 뜬다. */
    private static String classPath() {
        try {
            List<String> jars = new ArrayList<>();
            Path unpacked = null;
            for (Class<?> type : List.of(DocumentProcess.class, PDDocument.class, FontBoxFont.class, IOUtils.class, HWPFile.class, LogFactory.class)) {
                URL jar = type.getProtectionDomain().getCodeSource().getLocation();
                if (jar.getProtocol().equals("file")) {
                    jars.add(Path.of(jar.toURI()).toString());
                    continue;
                }
                if (unpacked == null) unpacked = temporaryFolder();
                jars.add(unpack(jar, unpacked).toString());
            }
            return String.join(File.pathSeparator, jars);
        } catch (IOException | URISyntaxException failure) {
            throw new IllegalStateException("cannot prepare the document reader", failure);
        }
    }

    private static Path temporaryFolder() throws IOException {
        Path folder = Files.createTempDirectory("document-reader-");
        folder.toFile().deleteOnExit();
        return folder;
    }

    /** 운영의 실행 jar 는 이 jar 들을 안에 담고 있어({@code jar:nested:/app/acting-api.jar/!BOOT-INF/lib/pdfbox-3.0.8.jar!/}) 자식이 바로 읽지 못한다. */
    private static Path unpack(URL jar, Path folder) throws IOException {
        String nested = jar.toString().substring("jar:".length(), jar.toString().length() - "!/".length());
        Path copy = folder.resolve(nested.substring(nested.lastIndexOf('/') + 1));
        try (InputStream in = URI.create(nested).toURL().openStream()) {
            Files.copy(in, copy);
        }
        copy.toFile().deleteOnExit();
        return copy;
    }
}
