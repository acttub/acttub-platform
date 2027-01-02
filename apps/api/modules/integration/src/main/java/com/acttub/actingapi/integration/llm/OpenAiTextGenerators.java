package com.acttub.actingapi.integration.llm;

import com.acttub.actingapi.integration.ai.AiGateway;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 기능별 OpenAI 키로 부르는 생성기 모음. 대본 배역의 성별 묻기와 배우 기억은 각자 전용 키를 읽는다
 * (OPENAI_SCRIPT_SPLIT_API_KEY, OPENAI_MEMORY_API_KEY). 키가 비면 그 기능의 호출이 실패한다.
 *
 * <p>왜 {@code TextGenerator} 빈을 여럿 두지 않는가: 인자 없이 {@code TextGenerator} 를 받는
 * 테스트 대역(@Primary·@MockitoBean)이 모호해진다. 그래서 기능 생성기는 이 한 빈이 호출 시점에 내준다.
 * 운영에는 {@code TextGenerator} 빈이 없다. 테스트가 대역을 두면 모든 기능이 그 대역을 쓴다.
 */
@Component
public class OpenAiTextGenerators {
    static final String SCRIPT_SPLIT_KEY = "OPENAI_SCRIPT_SPLIT_API_KEY";
    static final String MEMORY_KEY = "OPENAI_MEMORY_API_KEY";

    private final ObjectProvider<TextGenerator> replacement;
    private final java.util.function.Function<String, TextGenerator> factory;
    private final java.util.concurrent.ConcurrentHashMap<String, TextGenerator> cache =
            new java.util.concurrent.ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public OpenAiTextGenerators(ObjectMapper objectMapper, ObjectProvider<TextGenerator> replacement,
            AiGateway gateway) {
        this(replacement, keyName -> new OpenAiResponsesClient(objectMapper, keyName, gateway));
    }

    OpenAiTextGenerators(ObjectProvider<TextGenerator> replacement,
            java.util.function.Function<String, TextGenerator> factory) {
        this.replacement = replacement;
        this.factory = factory;
    }

    public TextGenerator scriptSplit() {
        return feature(SCRIPT_SPLIT_KEY);
    }

    public TextGenerator memory() {
        return feature(MEMORY_KEY);
    }

    private TextGenerator feature(String keyName) {
        TextGenerator replaced = replacement.getIfAvailable();
        return replaced != null ? replaced : cache.computeIfAbsent(keyName, factory);
    }
}
