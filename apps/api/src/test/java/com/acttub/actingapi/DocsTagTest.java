package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * {@code apps/api} 밖의 파일(기능 스펙, 구조·배포 문서, 앱의 예시 대본)을 읽는 시험에는 {@code @Tag("docs")} 가 있다. 그 파일만
 * 바뀌었으면 /verify 는 이 태그가 붙은 시험만 돌린다({@code .github/scripts/ci-changes.sh} 의 api_docs).
 */
class DocsTagTest {

    private static final Path TESTS = Path.of("src/test/java");

    /** 시험은 {@code apps/api} 에서 돌므로 그 밖의 파일은 {@code ..} 로 시작하는 경로로 연다. */
    private static final Pattern OUTSIDE = Pattern.compile("Path\\.of\\(\"\\.\\.");

    @Test
    void testsThatReadFilesOutsideTheAppAreTagged() throws IOException {
        Set<String> tagged = new TreeSet<>();
        Set<String> untagged = new TreeSet<>();
        try (Stream<Path> files = Files.walk(TESTS)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (OUTSIDE.matcher(source).find()) {
                    (source.contains("@Tag(\"docs\")") ? tagged : untagged).add(file.getFileName().toString());
                }
            }
        }

        assertThat(untagged)
                .as("apps/api 밖의 파일을 읽는 시험이다. 읽는 시험(클래스나 메서드)에 @Tag(\"docs\") 를 붙이고, 읽는 파일이"
                        + " .github/scripts/ci-changes.sh 의 api_docs 목록에 있는지 본다")
                .isEmpty();
        assertThat(tagged).as("찾는 식이 어긋나 아무것도 못 찾고 통과하지 않게").contains("SpecStructureTest.java");
    }
}
