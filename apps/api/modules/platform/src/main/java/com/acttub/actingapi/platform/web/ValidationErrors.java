package com.acttub.actingapi.platform.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** API 문서의 기본 규칙과 달리 422 응답을 적거나({@code true}) 빼야 하는({@code false}) 핸들러에 붙인다. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidationErrors {
    boolean value() default true;
}
