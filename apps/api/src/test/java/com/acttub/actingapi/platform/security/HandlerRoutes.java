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
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class HandlerRoutes {

    private static final String CLASS_FILES = "classpath*:com/acttub/actingapi/**/*.class";

    private HandlerRoutes() {
    }

    public record Route(String method, String pattern, HandlerMethod handler) {

        String samplePath() {
            return pattern.replaceAll("\\{[^}]+}", "x");
        }

        @Override
        public String toString() {
            return method + " " + pattern;
        }
    }

    private static final List<Route> ROUTES = scan();

    public static List<Route> all() {
        return ROUTES;
    }

    static AccessLevel level(String method, String path) {
        PathContainer asked = PathContainer.parsePath(path);
        Route chosen = ROUTES.stream()
                .filter(route -> route.method().equals(method))
                .filter(route -> PathPatternParser.defaultInstance.parse(route.pattern()).matches(asked))
                .min(Comparator.comparing(
                        route -> PathPatternParser.defaultInstance.parse(route.pattern()), PathPattern.SPECIFICITY_COMPARATOR))
                .orElseThrow(() -> new AssertionError(method + " " + path + " 를 받는 핸들러가 없다"));
        return ConsentGateInterceptor.declaredLevel(chosen.handler())
                .orElseThrow(() -> new AssertionError(chosen + " 에 접근 등급 표시가 없다"));
    }

    private static List<Route> scan() {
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
        return List.copyOf(routes);
    }

    /** 컴포넌트 스캐너는 조건({@code @ConditionalOn…})이 안 맞는 클래스를 빼므로 쓰지 않고 클래스 파일의 애노테이션만 읽는다. */
    private static List<Class<?>> controllers() {
        CachingMetadataReaderFactory readers = new CachingMetadataReaderFactory();
        List<Class<?>> controllers = new ArrayList<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources(CLASS_FILES)) {
                if (file.getURL().toString().contains("/java/test/")) {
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
