package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 대본 폴더({@code app/script}·{@code domain/script})로 가는 길은 한 방향이다. 회차·녹음·목소리 코드는 대본 쪽을 쓰지 않는다
 * (docs/ARCHITECTURE.md 「api 층 규칙」).
 *
 * <p>클래스 파일이 아니라 소스를 읽는다. 컴파일러가 상수 값을 쓰는 쪽에 그대로 넣어 클래스 파일에는 그 참조가 남지 않는다.
 */
class ScriptPackageTest {

    private static final Pattern LAYER = Pattern.compile("com/acttub/actingapi/reading/reading/(app|domain)/(script/)?\\w+\\.java");

    private static final Pattern SCRIPT = Pattern.compile("com\\.acttub\\.actingapi\\.reading\\.reading\\.(app|domain)\\.script\\b");

    @Test
    @DisplayName("회차·녹음·목소리 코드는 대본 폴더를 쓰지 않는다")
    void theRestOfReadingDoesNotUseTheScriptPackages() throws IOException {
        Set<String> script = new TreeSet<>();
        Set<String> rest = new TreeSet<>();
        Set<String> crossing = new TreeSet<>();
        for (Map.Entry<String, Path> file : MainSources.javaFiles().entrySet()) {
            var layer = LAYER.matcher(file.getKey());
            if (!layer.matches()) continue;
            if (layer.group(2) != null) {
                script.add(file.getKey());
                continue;
            }
            rest.add(file.getKey());
            if (SCRIPT.matcher(Files.readString(file.getValue())).find()) crossing.add(file.getKey());
        }

        assertThat(script).as("대본 폴더를 못 찾았다").hasSizeGreaterThan(30);
        assertThat(rest).as("바깥 파일을 못 찾았다").hasSizeGreaterThan(30);
        assertThat(crossing).as("대본 쪽에 있는 것을 써야 하면 그것을 바깥으로 옮긴다").isEmpty();
    }
}
