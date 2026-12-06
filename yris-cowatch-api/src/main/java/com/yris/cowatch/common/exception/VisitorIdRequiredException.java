package com.yris.cowatch.common.exception;

import java.io.Serial;

/**
 * 방문자 번호 헤더가 없거나 형식이 틀림 — 400 {@code visitor-id-required}.
 *
 * <p>{@code common}에 있는 것은 방문자 번호 판독 공통 경로({@code VisitorIds.require})가 던지기 때문이다.
 */
public class VisitorIdRequiredException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public VisitorIdRequiredException() {
    super(CommonErrorCode.VISITOR_ID_REQUIRED, null);
  }
}
