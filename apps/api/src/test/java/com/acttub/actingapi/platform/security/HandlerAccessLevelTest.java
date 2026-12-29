package com.acttub.actingapi.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

class HandlerAccessLevelTest {

    private final List<String> called = new ArrayList<>();
    private final ConsentGateInterceptor interceptor =
            new ConsentGateInterceptor(new RecordingGate(called), RecordingGate.operators(called));

    @Test
    void everyHandlerDeclaresItsAccessLevel() {
        List<String> unmarked = HandlerRoutes.all().stream()
                .filter(route -> ConsentGateInterceptor.declaredLevel(route.handler()).isEmpty())
                .map(route -> route + " (" + route.handler().getShortLogMessage() + ")")
                .toList();

        assertThat(unmarked)
                .as("접근 등급 표시가 없는 핸들러다. 컨트롤러나 핸들러 메서드에 @Access 를 붙인다")
                .isEmpty();
    }

    @Test
    void theMarkOnAMethodWinsOverTheMarkOnItsController() throws NoSuchMethodException {
        assertThat(ConsentGateInterceptor.declaredLevel(handler(new Marked(), "inherited"))).contains(AccessLevel.PROTECTED);
        assertThat(ConsentGateInterceptor.declaredLevel(handler(new Marked(), "own"))).contains(AccessLevel.OUTSIDE_GATE);
    }

    @Test
    void aHandlerWithoutAMarkHasNoLevel() throws NoSuchMethodException {
        assertThat(ConsentGateInterceptor.declaredLevel(handler(new Unmarked(), "forgotten"))).isEmpty();
    }

    @Test
    void aRequestGoesThroughTheGateItsHandlerIsMarkedWith() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Marked(), new Unmarked()).addInterceptors(interceptor).build();

        mvc.perform(get("/v2/marked/own")).andExpect(status().isOk());
        assertThat(called).as("게이트 밖으로 표시한 핸들러").isEmpty();

        mvc.perform(get("/v2/marked/inherited")).andExpect(status().isOk());
        assertThat(called).as("컨트롤러의 표시를 따르는 핸들러").containsExactly("gatedUser");
    }

    /** 운영 경로는 빠짐없이 운영자 등급이고, 운영자 등급은 운영 경로에만 쓴다. */
    @Test
    void everyAdminHandlerAsksForTheOperatorToken() {
        assertThat(HandlerRoutes.all()).allSatisfy(route ->
                assertThat(ConsentGateInterceptor.declaredLevel(route.handler()).orElseThrow() == AccessLevel.OPERATOR)
                        .as(route.toString())
                        .isEqualTo(route.pattern().startsWith("/v2/admin/")));
    }

    @Test
    void anUnmarkedHandlerUnderV2IsClosed() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Marked(), new Unmarked()).addInterceptors(interceptor).build();

        mvc.perform(get("/v2/unmarked"));
        assertThat(called).as("표시를 빠뜨린 /v2 핸들러").containsExactly("gatedUser");

        called.clear();
        mvc.perform(get("/outside/unmarked"));
        assertThat(called).as("/v2 밖의 핸들러").isEmpty();
    }

    @Test
    void aMethodTheHandlerDoesNotDeclareIsClosed() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Marked(), new Unmarked()).addInterceptors(interceptor).build();

        // Spring 은 HEAD 를 GET 핸들러에 맡긴다.
        mvc.perform(head("/v2/marked/own"));
        assertThat(called).as("GET 만 받는 게이트 밖 핸들러의 HEAD").containsExactly("gatedUser");

        called.clear();
        mvc.perform(head(URI.create("/%762/marked/own")));
        assertThat(called).as("같은 경로를 퍼센트 인코딩으로 적은 HEAD").containsExactly("gatedUser");

        // OPTIONS 는 프레임워크의 핸들러가 답한다.
        called.clear();
        mvc.perform(options("/v2/marked/own"));
        assertThat(called).as("OPTIONS").containsExactly("gatedUser");

        called.clear();
        mvc.perform(head("/v2/marked/any-method")).andExpect(status().isOk());
        assertThat(called).as("메서드를 가리지 않는 게이트 밖 핸들러의 HEAD").isEmpty();
    }

    @Test
    void anOperatorHandlerAsksForTheOperatorTokenOnHeadToo() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Operators()).addInterceptors(interceptor).build();

        mvc.perform(head("/v2/admin/marked"));
        assertThat(called).as("운영자 GET 핸들러의 HEAD").containsExactly("operator");
    }

    static HandlerMethod handler(Object controller, String method) throws NoSuchMethodException {
        return new HandlerMethod(controller, controller.getClass().getDeclaredMethod(method));
    }

    @RestController
    @Access(AccessLevel.PROTECTED)
    static class Marked {
        @GetMapping("/v2/marked/inherited")
        String inherited() {
            return "inherited";
        }

        @GetMapping("/v2/marked/own")
        @Access(AccessLevel.OUTSIDE_GATE)
        String own() {
            return "own";
        }

        @RequestMapping("/v2/marked/any-method")
        @Access(AccessLevel.OUTSIDE_GATE)
        String anyMethod() {
            return "any";
        }
    }

    @RestController
    @Access(AccessLevel.OPERATOR)
    static class Operators {
        @GetMapping("/v2/admin/marked")
        String marked() {
            return "marked";
        }
    }

    @RestController
    static class Unmarked {
        @GetMapping({"/v2/unmarked", "/outside/unmarked"})
        String forgotten() {
            return "forgotten";
        }
    }
}
