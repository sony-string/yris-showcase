package com.yris.core.common.exception;

import java.io.Serial;

/**
 * AT 없음·서명/만료 실패, 또는 탈퇴 계정의 잔여 AT — 401 {@code unauthenticated} (ARCH §5).
 *
 * <p>common에 있는 것은 인증 사용자 조회 공통 경로(필터·ArgumentResolver)가 던지기 때문이다 — 그 경로는 도메인 패키지를 참조할 수
 * 없다(ArchUnit "common은 도메인 패키지를 역참조하지 않는다").
 *
 * <p>재발급 경로의 거부는 이 예외가 아니라 {@code refresh-rejected}다 — FE가 "AT 재발급으로 회복 가능한 실패"와 "세션 종료"를 구분해야 하기
 * 때문이다(auth.md FE 공통 규칙의 401 → refresh 1회).
 */
public class UnauthenticatedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public UnauthenticatedException(String detail) {
    super(ErrorCode.UNAUTHENTICATED, detail);
  }
}
