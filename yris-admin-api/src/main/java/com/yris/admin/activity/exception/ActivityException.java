package com.yris.admin.activity.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 활동 기록 조회가 내는 실패 전부.
 *
 * <p>조회 전용 화면이라 셋뿐이다 — 파라미터 위반, 작품 부재, 계약 장애. 범위 밖 페이지는 실패가 아니라 빈 목록이다. 코드마다 클래스를 두지 않는 근거는 형제 도메인과
 * 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없다.
 */
public class ActivityException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private ActivityException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 경로·쿼리 파라미터가 형식·허용 범위를 벗어났다 — 모르는 갈래, 역전된 기간, 페이지 인자. 무엇이 어긋났는지는 {@code detail}이 말한다. */
  public static ActivityException invalidRequest(String detail) {
    return new ActivityException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 작품이 등록 표면에 없다. */
  public static ActivityException notFound(String detail) {
    return new ActivityException(ErrorCode.NOT_FOUND, detail);
  }

  /** 계약 접근이 장애로 실패했다 — 재시도가 곧 복구다. */
  public static ActivityException upstreamUnavailable(String detail) {
    return new ActivityException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
