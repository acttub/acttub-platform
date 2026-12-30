package com.acttub.actingapi.platform.web;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.validation.Errors;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * 요청 본문의 검증 오류를 앞에서부터 {@link ApiErrorAdvice#MAX_ERRORS}개만 Spring 의 오류로 옮긴다. Spring 은 하나를 옮길 때마다 앞서
 * 옮긴 것을 모두 훑고 오류마다 코드 문자열을 여럿 만들어, 항목이 많은 목록이 모두 틀리면 요청 하나가 몇 초와 수십 MB 를 쓴다. 그래서 응답을
 * 만들 때가 아니라 여기서 줄인다.
 */
final class FirstErrorsValidator extends SpringValidatorAdapter {
    private final ApiErrorAdvice advice;

    FirstErrorsValidator(Validator validator, ApiErrorAdvice advice) {
        super(validator);
        this.advice = advice;
    }

    @Override
    protected void processConstraintViolations(Set<ConstraintViolation<Object>> violations, Errors errors) {
        super.processConstraintViolations(
                violations.size() <= ApiErrorAdvice.MAX_ERRORS ? violations : first(violations), errors);
    }

    private Set<ConstraintViolation<Object>> first(Set<ConstraintViolation<Object>> violations) {
        return violations.stream()
                .map(violation -> new Placed(
                        violation, advice.order(violation.getRootBeanClass(), determineField(violation))))
                .sorted((left, right) -> ApiErrorAdvice.compareOrder(left.order(), right.order()))
                .limit(ApiErrorAdvice.MAX_ERRORS)
                .map(Placed::violation)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private record Placed(ConstraintViolation<Object> violation, List<Integer> order) {
    }
}
