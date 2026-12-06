package com.yris.cowatch.common.exception;

import java.io.Serial;

/**
 * 회원만 쓰는 기능을 비회원 토큰으로 불렀다 — 403 {@code member-required}.
 *
 * <p>{@code common}에 있는 것은 인증 사용자 해석 공통 경로(인자 해석기)가 던지기 때문이다 — 그 경로는 도메인 패키지를 참조할 수 없다.
 */
public class MemberRequiredException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public MemberRequiredException() {
    super(CommonErrorCode.MEMBER_REQUIRED, null);
  }
}
