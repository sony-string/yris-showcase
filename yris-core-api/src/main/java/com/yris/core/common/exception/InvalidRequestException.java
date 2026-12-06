package com.yris.core.common.exception;

import java.io.Serial;

/**
 * 요청 형식 위반 — 400 {@code invalid-request}.
 *
 * <p>Bean Validation이 잡는 Request DTO 위반은 advice가 프레임워크 예외에서 변환하고, 이 예외는 DTO가 없는 자리(쿼리 파라미터 파싱 등)에서
 * 컨트롤러가 직접 던진다. 의미 위반(서비스 판정)은 400이 아니라 422·403이므로 이 예외를 쓰지 않는다(SPEC §3의 400/422 구분 기준).
 */
public class InvalidRequestException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public InvalidRequestException(String detail) {
    super(ErrorCode.INVALID_REQUEST, detail);
  }
}
