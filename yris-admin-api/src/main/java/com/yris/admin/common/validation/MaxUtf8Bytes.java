package com.yris.admin.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 문자열의 UTF-8 인코딩 길이 상한.
 *
 * <p>표준 {@code @Size}는 <strong>문자 수</strong>를 센다. 한글 한 글자가 UTF-8로 3바이트라, 바이트 상한을 문자 수로 대신하면 한글 입력에서
 * 그대로 샌다.
 *
 * <p>{@code null}은 위반이 아니다 — 필수 여부는 {@code @NotNull}·{@code @NotBlank}가 따로 말한다.
 */
@Documented
@Constraint(validatedBy = MaxUtf8BytesValidator.class)
@Target({
  ElementType.METHOD,
  ElementType.FIELD,
  ElementType.ANNOTATION_TYPE,
  ElementType.CONSTRUCTOR,
  ElementType.PARAMETER,
  ElementType.TYPE_USE
})
@Retention(RetentionPolicy.RUNTIME)
public @interface MaxUtf8Bytes {

  /** 허용하는 최대 바이트 수. */
  int value();

  String message() default "must be at most {value} bytes in UTF-8";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
