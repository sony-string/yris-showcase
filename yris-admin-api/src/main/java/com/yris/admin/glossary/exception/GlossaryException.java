package com.yris.admin.glossary.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 글로서리 탭의 조회·교정·회수·철회가 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여 준다.
 */
public class GlossaryException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private GlossaryException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 교정값·철회 사유·수기 사전 표면이 비었거나 공백뿐이다. 어느 항목인지는 {@code detail}이 말한다. */
  public static GlossaryException invalidRequest(String detail) {
    return new GlossaryException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 등재나 수기 사전 행이 계약 표면에 없다. */
  public static GlossaryException notFound(String detail) {
    return new GlossaryException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 그 등재에 미소화 교정 명령이 이미 걸려 있다.
   *
   * <p>덮으면 어드민이 앞서 적재한 값이 사라진다. 다음 행동은 재적재가 아니라 회수이므로 {@link ErrorCode#COMMAND_CONSUMED}와 갈라 낸다.
   */
  public static GlossaryException correctionPending(String detail) {
    return new GlossaryException(ErrorCode.CORRECTION_PENDING, detail);
  }

  /** 회수할 미소화 명령이 그 등재에 없다 — 이미 소화됐거나 이미 취소됐다. */
  public static GlossaryException commandConsumed(String detail) {
    return new GlossaryException(ErrorCode.COMMAND_CONSUMED, detail);
  }

  /** 계약이 검증 사유로 거부했다 — 재시도가 영영 실패한다. */
  public static GlossaryException contractRejected(String detail) {
    return new GlossaryException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 계약 접근이 장애로 실패했다 — 재시도가 곧 복구다. */
  public static GlossaryException upstreamUnavailable(String detail) {
    return new GlossaryException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
