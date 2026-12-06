package com.yris.admin.subtitlemapping.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 자막 매핑 탭의 조회·매핑이 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여 준다.
 *
 * <p>주소 값 실패의 팩토리가 없는 것이 의도다 — 빈 값·{@code http://}·축 밖 회차 전부 계약 거부({@link #contractRejected})로
 * 일원화한다(같은 검증 규칙을 두 벌 유지하지 않는다 — ARCH §5).
 */
public class SubtitleMappingException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private SubtitleMappingException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 그 작품이 등록 표면에 없다 — 등록됐으나 축이 빈 경우는 이 실패가 아니라 빈 축 200이다(US-1.8). */
  public static SubtitleMappingException notFound(String detail) {
    return new SubtitleMappingException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 계약이 검증 사유로 거부했다 — 재시도가 영영 실패한다.
   *
   * <p>{@code detail}에 계약의 거부 사유 <strong>원문(한국어)</strong>이 실리고 화면이 그것을 행에 그대로 표시한다 — 슬러그 하나가 거부 갈래
   * 전부를 덮으므로 사유는 {@code detail}이 나른다(조용한 성공 금지, FR-5).
   */
  public static SubtitleMappingException contractRejected(String detail) {
    return new SubtitleMappingException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 계약 접근이 장애로 실패했다 — 재시도가 곧 복구다. */
  public static SubtitleMappingException upstreamUnavailable(String detail) {
    return new SubtitleMappingException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
