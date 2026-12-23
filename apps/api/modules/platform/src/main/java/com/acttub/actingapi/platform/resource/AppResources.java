package com.acttub.actingapi.platform.resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * jar 에 든 앱 리소스(지시문·JSON 계약·글꼴·모델 파일)를 읽는 곳. 처음 쓰일 때, 곧 서버가 켜질 때 폴더를 통째로 읽어 메모리에
 * 두고 그 뒤로는 jar 를 열지 않는다. 가상 스레드가 요청 중에 jar 를 읽으면 클래스를 불러오는 다른 요청과 서로 기다리다 API 전체가
 * 멈출 수 있다(SOMA-1312). {@code JarResourceBoundaryTest} 가 허용한 파일 밖에서 jar 를 읽으면 그 테스트가 실패한다.
 */
public final class AppResources {

    /** 읽어 둘 폴더. {@code db/migration} 은 Flyway 가 켜질 때 직접 읽는다. */
    private static final List<String> FOLDERS = List.of("admin", "admissions", "app-config", "coach", "coaching",
            "consent-docs", "models", "reading", "report", "share-frame", "summary");

    private static final Map<String, byte[]> FILES = readFolders();

    private AppResources() {
    }

    /** @param path {@code /coach/coach-v2-prompt.txt} 처럼 {@code /} 로 시작하는 경로 */
    public static String text(String path) {
        return new String(bytes(path), StandardCharsets.UTF_8);
    }

    public static InputStream open(String path) {
        return new ByteArrayInputStream(bytes(path));
    }

    public static boolean exists(String path) {
        return FILES.containsKey(path);
    }

    /**
     * 파일을 정적 상수에 담는 클래스를 지금 초기화한다. 켜질 때 만들어지는 빈이 부른다. 파일이 빠졌으면 여기서 예외가 나 서버가 뜨지
     * 않는다. 부르지 않으면 그 클래스를 처음 쓰는 요청에서야 드러난다.
     */
    public static void initialize(Class<?>... holders) {
        for (Class<?> holder : holders) {
            try {
                Class.forName(holder.getName(), true, holder.getClassLoader());
            } catch (ClassNotFoundException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    /** 읽어 둔 배열 그대로다. 받은 쪽이 고치지 않는다. */
    public static byte[] bytes(String path) {
        byte[] bytes = FILES.get(path);
        if (bytes == null) {
            throw new IllegalStateException("missing resource: " + path);
        }
        return bytes;
    }

    private static Map<String, byte[]> readFolders() {
        var resolver = new PathMatchingResourcePatternResolver(AppResources.class.getClassLoader());
        Map<String, byte[]> files = new HashMap<>();
        try {
            for (String folder : FOLDERS) {
                for (Resource root : resolver.getResources("classpath*:" + folder + "/")) {
                    String base = root.getURL().toString();
                    for (Resource file : resolver.getResources(base + "**")) {
                        String url = file.getURL().toString();
                        if (!url.endsWith("/")) {
                            // 같은 경로가 여럿이면 getResourceAsStream 처럼 classpath 에서 앞선 것을 쓴다.
                            files.putIfAbsent("/" + folder + "/" + url.substring(base.length()), file.getContentAsByteArray());
                        }
                    }
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("cannot read app resources", failure);
        }
        return Map.copyOf(files);
    }
}
