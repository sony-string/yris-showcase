package com.yris.cowatch.common.exception;

import java.io.Serial;

/**
 * HTTP 동시 처리 상한에 닿음 — 503 {@code server-busy}.
 *
 * <p>컨트롤러가 아니라 요청 필터가 만들어 공통 오류 처리기로 넘긴다. 필터가 응답을 손수 쓰면 본문 형식과 {@code Cache-Control}이 다른 오류 응답과
 * 갈린다.
 */
public class ServerBusyException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public ServerBusyException() {
    super(CommonErrorCode.SERVER_BUSY, null);
  }
}
