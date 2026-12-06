package com.yris.admin.enrichment.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 보강 후보 검수가 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없다.
 *
 * <p>실패 일곱이 셋으로 나뉜다. <strong>요청이 틀렸다</strong>(본문·좁히기 형식) · <strong>지금 그 조작이 성립하지
 * 않는다</strong>(부재·재판정·소화됨) · <strong>계약 쪽에서 났다</strong>(형태 거부·장애). 마지막 둘을 가르는 축은 재시도가 복구인가 하나다 — 한
 * 덩어리로 접으면 어드민이 원인을 모른 채 무한 재시도한다.
 */
public class EnrichmentException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private EnrichmentException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 본문 검증 위반 — 반려 사유 누락·판정값 무효. 무엇이 어긋났는지는 {@code detail}이 말한다. */
  public static EnrichmentException invalidRequest(String detail) {
    return new EnrichmentException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 좁히기·쪽 파라미터가 형식·허용 어휘를 벗어났다 — 구간 역순·조건 슬러그 무효를 포함한다. */
  public static EnrichmentException invalidQuery(String detail) {
    return new EnrichmentException(ErrorCode.INVALID_QUERY, detail);
  }

  /**
   * 그 작품의 대기 후보에 그 후보가 없다 — 적재에만 선다.
   *
   * <p>다른 작품의 후보를 지목한 경우도 여기다. 경로의 작품과 후보 행의 작품이 다르면 워크스페이스 경계가 새므로 실존으로 보지 않는다.
   */
  public static EnrichmentException notFound(String detail) {
    return new EnrichmentException(ErrorCode.NOT_FOUND, detail);
  }

  /** 이미 미소화 판정이 걸린 후보에 판정을 다시 적재했다 — 다음 행동은 재시도가 아니라 회수다. */
  public static EnrichmentException decisionPending(String detail) {
    return new EnrichmentException(ErrorCode.DECISION_PENDING, detail);
  }

  /** 회수하려는 판정이 이미 소화됐다 — 취소는 롤백이 아니라 소화 전 회수다. */
  public static EnrichmentException commandConsumed(String detail) {
    return new EnrichmentException(ErrorCode.COMMAND_CONSUMED, detail);
  }

  /** 계약이 형태 검증 사유로 거부했다 — 재시도가 영영 실패하므로 화면이 재시도를 권하지 않는다. */
  public static EnrichmentException contractRejected(String detail) {
    return new EnrichmentException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 계약 접근이 장애로 실패했다 — 재시도가 곧 복구다. 빈 큐(200·0건)와 상태코드로 갈린다. */
  public static EnrichmentException upstreamUnavailable(String detail) {
    return new EnrichmentException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
