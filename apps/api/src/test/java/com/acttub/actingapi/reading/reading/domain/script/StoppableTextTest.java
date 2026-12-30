package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.support.ProductionClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 시간이 다 된 나누기를 멈추는 신호 (reading.script 「나누기 작업」). */
class StoppableTextTest {

    @Test
    @DisplayName("정규식 하나가 끝나지 않는 동안에도 멈추라는 신호를 받으면 멈춘다")
    void aRunningPatternStops() throws Exception {
        Matcher endless = StoppableText.matcher(Pattern.compile("(?:가+)+나"), "가".repeat(100_000));

        assertThat(stopped(endless::find)).isInstanceOf(CancellationException.class);
    }

    @Test
    @DisplayName("신호를 받은 스레드에서는 나누기가 첫 줄에서 멈춘다")
    void aSplitStops() throws Exception {
        assertThat(stopped(() -> {
            while (true) {
                ScriptSplit.of(null, "철수: 안녕\n영희: 그래", "paste", null, false);
            }
        })).isInstanceOf(CancellationException.class);
    }

    @Test
    @DisplayName("나누기 코드는 정규식을 StoppableText.matcher 로만 돌린다 — Pattern.matcher 는 시간이 넘어도 멈추지 않는다")
    void theSplitUsesNoOtherMatcher() {
        Set<Class<?>> split = Set.of(RuleSplit.class, SplitRows.class, SplitDraft.class, CharacterNames.class, SpeakerGroups.class, RuleLanguage.class);
        Set<String> checked = new TreeSet<>();
        Set<String> direct = new TreeSet<>();
        for (JavaClass type : ProductionClasses.get()) {
            if (split.stream().noneMatch(owner -> type.getName().equals(owner.getName()) || type.getName().startsWith(owner.getName() + "$"))) {
                continue;
            }
            type.getMethodCallsFromSelf().stream().filter(call -> call.getName().equals("matcher")).forEach(call -> {
                checked.add(call.getTargetOwner().getSimpleName());
                if (call.getTargetOwner().isEquivalentTo(Pattern.class)) direct.add(call.getSourceCodeLocation().toString());
            });
        }

        assertThat(checked).contains("StoppableText");
        assertThat(direct).isEmpty();
    }

    @Test
    @DisplayName("신호가 없으면 긴 글도 정규식의 결과가 그대로다")
    void theResultIsTheSame() {
        String text = "가나".repeat(5_000) + "다";
        Matcher found = StoppableText.matcher(Pattern.compile("(나+)(다)"), text);

        assertThat(found.find()).isTrue();
        assertThat(found.group(1) + found.group(2)).isEqualTo("나다");
        assertThat(StoppableText.matcher(Pattern.compile("나"), text).replaceAll("")).isEqualTo("가".repeat(5_000) + "다");
    }

    /** 일을 시작하고 잠시 뒤 멈추라고 한다. 던진 예외를 돌려준다. */
    private static Throwable stopped(BooleanSupplier work) throws Exception {
        CompletableFuture<Throwable> thrown = new CompletableFuture<>();
        Thread worker = Thread.ofPlatform().daemon(true).start(() -> thrown.complete(catchThrowable(work::getAsBoolean)));
        assertThat(worker.join(Duration.ofMillis(100))).as("아직 돈다").isFalse();
        worker.interrupt();
        return thrown.get(10, TimeUnit.SECONDS);
    }
}
