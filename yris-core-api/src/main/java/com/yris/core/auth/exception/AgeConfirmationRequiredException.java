package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/** 새 비회원을 만들려는데 만 14세 이상 확인이 없다 — 400 {@code age-confirmation-required}. */
public class AgeConfirmationRequiredException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "비회원으로 참여하려면 만 14세 이상인지 확인해 주세요.";

  public AgeConfirmationRequiredException() {
    super(ErrorCode.AGE_CONFIRMATION_REQUIRED, DETAIL);
  }
}
