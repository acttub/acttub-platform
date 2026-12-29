package com.acttub.actingapi.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * main 자바 소스를 찾는다. 소스는 실행 모듈의 {@code src/main/java}와 모듈마다의 {@code modules/<모듈>/src/main/java}에
 * 나뉘어 있다(ADR-042). 패키지 경로는 어느 모듈에 있든 같으므로, 소스를 읽는 시험은 파일을 패키지 경로로 가리킨다.
 * 시험은 {@code apps/api}에서 돈다.
 */
public final class MainSources {

    private static final Path PROGRAM = Path.of("src/main/java");

    private static final Path MODULES = Path.of("modules");

    private static final String PACKAGE = "com/acttub/actingapi/";

    private MainSources() {
    }

    /** 소스 뿌리. 실행 모듈이 먼저이고 모듈은 이름순이다. */
    public static List<Path> roots() {
        List<Path> roots = new ArrayList<>(List.of(PROGRAM));
        try (Stream<Path> modules = Files.list(MODULES)) {
            modules.map(module -> module.resolve("src/main/java")).filter(Files::isDirectory).sorted().forEach(roots::add);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        if (roots.size() < 2) {
            throw new AssertionError("modules 아래 소스 뿌리를 못 찾았다. 시험이 apps/api 에서 도는지 본다");
        }
        return roots;
    }

    /** 자바 파일 전부. 키는 {@code src/main/java} 아래 상대 경로다({@code com/acttub/actingapi/...}). */
    public static Map<String, Path> javaFiles() {
        Map<String, Path> files = new TreeMap<>();
        for (Path root : roots()) {
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
                    Path previous = files.put(root.relativize(file).toString(), file);
                    if (previous != null) {
                        throw new AssertionError(file + " 와 " + previous + " 가 같은 클래스다");
                    }
                }
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return files;
    }

    /** {@link #javaFiles()} 가운데 {@code com/acttub/actingapi} 아래 파일. 키는 그 아래 상대 경로다({@code account/auth/AuthController.java}). */
    public static Map<String, Path> appFiles() {
        Map<String, Path> files = new TreeMap<>();
        javaFiles().forEach((path, file) -> {
            if (path.startsWith(PACKAGE)) {
                files.put(path.substring(PACKAGE.length()), file);
            }
        });
        return files;
    }

    /** {@code com/acttub/actingapi} 아래 그 패키지 폴더가 어느 소스 뿌리에든 있는가. */
    public static boolean hasPackage(String relative) {
        return roots().stream().anyMatch(root -> Files.isDirectory(root.resolve(PACKAGE + relative)));
    }

    /** 파일이 든 모듈. 실행 모듈의 파일이면 빈 문자열이다. */
    public static String moduleOf(Path file) {
        Path normalized = file.normalize();
        return normalized.startsWith(MODULES) ? normalized.getName(1).toString() : "";
    }
}
