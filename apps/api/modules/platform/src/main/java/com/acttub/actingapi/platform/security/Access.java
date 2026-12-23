package com.acttub.actingapi.platform.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 핸들러의 접근 등급 표시. 컨트롤러에 붙이면 그 컨트롤러의 핸들러 전부의 등급이고, 핸들러 메서드에 붙인 표시가 컨트롤러의 것을
 * 이긴다.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Access {
    AccessLevel value();
}
