package com.acttub.actingapi.platform.web;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.constraints.Size;

/**
 * 글에 붙은 {@code @Size} 를 코드 포인트로 센다. Hibernate Validator 는 UTF-16 으로 세어 이모지 하나를 둘로 본다. 그러면 본문을 풀기 전의
 * 검사({@link RequestBodyTreeValidator})와 도메인 규칙, DB 가 모두 받는 길이를 거절한다.
 */
public final class CodePointSizeValidator implements ConstraintValidator<Size, String> {
    private int min;
    private int max;

    @Override
    public void initialize(Size size) {
        min = size.min();
        max = size.max();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        int length = value.codePointCount(0, value.length());
        return length >= min && length <= max;
    }
}
