package com.acttub.actingapi.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 기능마다 따로 관리하는 검사 목록. 실행 모듈의 operation은 한 단계만 쓴다. */
public final class FeatureInventory {
    private static final Path ROOT = Path.of("src/test/resources/inventory");

    private FeatureInventory() { }

    /** 기능 경로 → 빈 줄과 주석을 뺀 줄. 같은 기능의 같은 이름은 파일 하나다. */
    public static Map<String, List<String>> read(String name) {
        Map<String, List<String>> result = new TreeMap<>();
        try (var files = Files.walk(ROOT)) {
            for (Path path : files.filter(file -> file.getFileName().toString().equals(name)).sorted().toList()) {
                String feature = ROOT.relativize(path.getParent()).toString();
                if (!feature.matches("operation|[a-z]+/[a-z]+")) {
                    throw new AssertionError("모듈/기능 아래에 목록을 둔다. " + path);
                }
                List<String> lines = Files.readAllLines(path).stream()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .toList();
                result.put(feature, lines);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return result;
    }
}
