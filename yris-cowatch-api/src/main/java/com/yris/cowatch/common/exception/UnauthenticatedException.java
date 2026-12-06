package com.yris.cowatch.common.exception;

import java.io.Serial;

/**
 * 토큰 없음·무효·만료 — 401 {@code unauthenticated}.
 *
 * <p>{@code common}에 있는 것은 인증 사용자 해석 공통 경로(인자 해석기)가 던지기 때문이다 — 그 경로는 도메인 패키지를 참조할 수 없다.
 */
public class UnauthenticatedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public UnauthenticatedException() {
    super(CommonErrorCode.UNAUTHENTICATED, null);
  }
}
