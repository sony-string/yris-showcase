package com.yris.core.event.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 시장 지수를 줄 수 없다 — 503 {@code event-market-unavailable}.
 *
 * <p>원천을 읽지 못했고 24시간 안에 읽어 둔 값도 없을 때다. 실패 원인(시간 초과·상태 코드·형식)은 본문에 싣지 않는다 — 서버 로그 몫이다.
 */
public class KurumiMarketUnavailableException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public KurumiMarketUnavailableException() {
    super(ErrorCode.EVENT_MARKET_UNAVAILABLE, "지금은 시장 지수를 불러올 수 없어요.");
  }
}
