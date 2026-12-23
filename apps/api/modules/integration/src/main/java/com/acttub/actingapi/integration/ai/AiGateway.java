package com.acttub.actingapi.integration.ai;

import java.io.IOException;
import java.time.Duration;
import java.util.Iterator;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class AiGateway {

    private final Sleeper sleeper;

    @Autowired
    public AiGateway() {
        this(Sleeper.real());
    }

    public AiGateway(Sleeper sleeper) {
        this.sleeper = sleeper;
    }

    /**
     * 붐빈 답과 연결 실패는 {@code kind} 의 대기를 다 쓸 때까지 다시 보낸다. 마지막 시도의 결과는 붐빈 답이면 그대로 돌려주고
     * 연결 실패면 그대로 던진다. 그 밖의 예외는 다시 보내지 않는다.
     */
    public <T> T call(AiCallKind kind, Attempt<T> attempt, Predicate<T> busy) throws IOException {
        Iterator<Duration> waits = kind.waits().iterator();
        while (true) {
            boolean last = !waits.hasNext();
            try {
                T answer = attempt.run();
                if (last || !busy.test(answer)) {
                    return answer;
                }
            } catch (IOException lost) {
                if (last) {
                    throw lost;
                }
            }
            sleeper.sleep(waits.next());
        }
    }

    @FunctionalInterface
    public interface Attempt<T> {
        T run() throws IOException;
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration);

        static Sleeper real() {
            return duration -> {
                try {
                    Thread.sleep(duration);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("AI 호출 재시도 대기가 중단됐습니다.", interrupted);
                }
            };
        }
    }
}
