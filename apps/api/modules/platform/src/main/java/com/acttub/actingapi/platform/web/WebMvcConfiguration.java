package com.acttub.actingapi.platform.web;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.HibernateValidatorConfiguration;
import org.hibernate.validator.cfg.ConstraintMapping;
import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * DTO 검증 인터셉터와 검증기를 건다.
 *
 * <p>동의 게이트는 {@code security}가 직접 등록한다({@code SecurityWebMvcConfiguration}). 실행 순서는
 * {@link InterceptorOrder}에 모여 있다.
 */
@Configuration(proxyBeanMethods = false)
class WebMvcConfiguration implements WebMvcConfigurer {
    private final RequestBodyValidationInterceptor bodyValidation;
    private final FirstErrorsValidator validator;

    WebMvcConfiguration(RequestBodyValidationInterceptor bodyValidation, Validator validator, ApiErrorAdvice advice) {
        this.bodyValidation = bodyValidation;
        this.validator = new FirstErrorsValidator(validator, advice);
    }

    /** 글의 {@code @Size} 만 우리 검사기로 바꾼다. 목록과 배열은 원래 검사기가 센다. */
    @Bean
    static ValidationConfigurationCustomizer codePointSize() {
        return configuration -> {
            HibernateValidatorConfiguration hibernate = (HibernateValidatorConfiguration) configuration;
            ConstraintMapping mapping = hibernate.createConstraintMapping();
            mapping.constraintDefinition(Size.class).includeExistingValidators(true).validatedBy(CodePointSizeValidator.class);
            hibernate.addMapping(mapping);
        };
    }

    @Override
    public FirstErrorsValidator getValidator() {
        return validator;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(bodyValidation).order(InterceptorOrder.BODY_VALIDATION);
    }
}
