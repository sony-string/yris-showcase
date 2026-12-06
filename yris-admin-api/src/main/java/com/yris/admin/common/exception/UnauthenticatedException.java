package com.yris.admin.common.exception;

import java.io.Serial;

/**
 * 유효한 세션 없이 보호 엔드포인트에 닿았다.
 *
 * <p>세션 검사는 도메인이 아니라 공용 인증 인터셉터가 하므로 이 예외도 공용 쪽에 산다 — 공용 코드는 도메인 패키지를 역참조할 수 없다.
 *
 * <p>{@code detail}이 상수인 것은 의도다. 세션 없음·만료·미상 식별자를 클라이언트가 구분할 이유가 없고, 구분되면 살아 있는 식별자를 골라낼 단서가 된다.
 */
public class UnauthenticatedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "Authentication required.";

  public UnauthenticatedException() {
    super(ErrorCode.UNAUTHENTICATED, DETAIL);
  }
}
