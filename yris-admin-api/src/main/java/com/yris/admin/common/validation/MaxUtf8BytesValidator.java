package com.yris.admin.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;

/** {@link MaxUtf8Bytes} 구현. */
public class MaxUtf8BytesValidator implements ConstraintValidator<MaxUtf8Bytes, String> {

  private int maxBytes;

  @Override
  public void initialize(MaxUtf8Bytes constraint) {
    this.maxBytes = constraint.value();
  }

  @Override
  public boolean isValid(String value, ConstraintValidatorContext context) {
    if (value == null) {
      return true;
    }
    return value.getBytes(StandardCharsets.UTF_8).length <= maxBytes;
  }
}
