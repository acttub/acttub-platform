package com.acttub.actingapi.platform.security;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 우리 컨트롤러의 핸들러 전부. 빈을 띄우지 않고 클래스에서 읽으므로 조건이 붙어 평소 기동에는 없는 컨트롤러(운영 토큰, PG 심사,
 * 웹 결제)도 든다. 경로와 메서드는 Spring 이 기동 때 쓰는 것과 같은 {@link RequestMappingHandlerMapping} 이 읽는다.
 */
final class HandlerRoutes {

    private static final String CLASS_FILES = "classpath*:com/acttub/actingapi/**/*.class";

    private HandlerRoutes() {
    }

    /** 메서드 하나와 경로 패턴 하나에 핸들러 하나. 메서드를 적지 않은 매핑은 {@code *} 한 줄이다. */
    record Route(String method, String pattern, HandlerMethod handler) {

        /** 패턴의 변수 자리를 채운 실제 경로 하나. */
        String samplePath() {
            return pattern.replaceAll("\\{[^}]+}", "x");
        }

        @Override
        public String toString() {
            return method + " " + pattern;
        }
    }

    static List<Route> all() {
        Mappings mappings = new Mappings();
        DefaultListableBeanFactory types = new DefaultListableBeanFactory();
        List<Route> routes = new ArrayList<>();
        for (Class<?> controller : controllers()) {
            types.registerBeanDefinition(controller.getName(), new RootBeanDefinition(controller));
            Map<Method, RequestMappingInfo> handlers = MethodIntrospector.selectMethods(
                    controller, (MethodIntrospector.MetadataLookup<RequestMappingInfo>) method -> mappings.of(method, controller));
            handlers.forEach((method, info) -> {
                HandlerMethod handler = new HandlerMethod(controller.getName(), types, method);
                Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                List<String> names = methods.isEmpty() ? List.of("*") : methods.stream().map(Enum::name).toList();
                for (String pattern : info.getPatternValues()) {
                    for (String name : names) {
                        routes.add(new Route(name, pattern, handler));
                    }
                }
            });
        }
        routes.sort(Comparator.comparing(Route::pattern).thenComparing(Route::method));
        if (routes.size() < 200) {
            throw new AssertionError("핸들러를 " + routes.size() + "개만 찾았다. 컨트롤러 찾기가 깨졌다");
        }
        return routes;
    }

    /**
     * {@code @Controller} 가 붙은 main 클래스. 컴포넌트 스캐너는 조건({@code @ConditionalOn…})이 안 맞는 클래스를 빼므로 쓰지
     * 않고 클래스 파일의 애노테이션만 읽는다.
     */
    private static List<Class<?>> controllers() {
        CachingMetadataReaderFactory readers = new CachingMetadataReaderFactory();
        List<Class<?>> controllers = new ArrayList<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources(CLASS_FILES)) {
                if (file.getURL().toString().contains("/test/")) {
                    continue;
                }
                AnnotationMetadata annotations = readers.getMetadataReader(file).getAnnotationMetadata();
                if (annotations.isAnnotated(Controller.class.getName())) {
                    controllers.add(Class.forName(annotations.getClassName()));
                }
            }
        } catch (IOException | ClassNotFoundException exception) {
            throw new AssertionError(exception);
        }
        controllers.sort(Comparator.comparing(Class::getName));
        return controllers;
    }

    /** {@code getMappingForMethod} 는 protected 다. 빈이 없는 컨텍스트로 초기화만 한다. */
    private static final class Mappings extends RequestMappingHandlerMapping {
        Mappings() {
            StaticApplicationContext empty = new StaticApplicationContext();
            empty.refresh();
            setApplicationContext(empty);
            afterPropertiesSet();
        }

        RequestMappingInfo of(Method method, Class<?> controller) {
            return getMappingForMethod(method, controller);
        }
    }
}
