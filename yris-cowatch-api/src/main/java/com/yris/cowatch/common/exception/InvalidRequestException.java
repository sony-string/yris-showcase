package com.yris.cowatch.common.exception;

import java.io.Serial;

/**
 * 요청 형식 위반 — 400 {@code invalid-request}.
 *
 * <p>Bean Validation·본문 파싱 실패는 {@link GlobalExceptionHandler}가 프레임워크 예외에서 바꾸고, 이 예외는 그 경로가 닿지 않는
 * 자리(직접 판정하는 필수 값 등)에서 던진다.
 */
public class InvalidRequestException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public InvalidRequestException() {
    super(CommonErrorCode.INVALID_REQUEST, null);
  }

  /**
   * @param detail 어느 필드가 틀렸는지만 적은 고정 문구(예: 「joinCode 형식이 올바르지 않습니다」) — 거부된 값은 싣지 않는다
   */
  public InvalidRequestException(String detail) {
    super(CommonErrorCode.INVALID_REQUEST, detail);
  }
}
