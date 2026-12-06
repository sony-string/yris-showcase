package com.yris.admin.song.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 삽입곡 링크 탭의 곡 저장·링크 판정·회수가 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여 준다.
 */
public class SongException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private SongException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 곡명·종류·회차 범위·수기 URL이 사전 검증에 걸렸다. 어느 항목인지는 {@code detail}이 말한다. */
  public static SongException invalidRequest(String detail) {
    return new SongException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 링크 행이 계약 표면에 없다 — 이 작품의 것이 아닌 링크도 같은 갈래다. */
  public static SongException notFound(String detail) {
    return new SongException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 그 자리(곡×플랫폼)에 미소화 판정 명령이 이미 걸려 있다.
   *
   * <p>겹쳐 쌓이면 소화 순서에 따라 결과가 갈린다. 다음 행동은 재적재가 아니라 회수이므로 {@link ErrorCode#COMMAND_CONSUMED}와 갈라 낸다.
   */
  public static SongException judgmentPending(String detail) {
    return new SongException(ErrorCode.JUDGMENT_PENDING, detail);
  }

  /** 회수할 미소화 명령이 그 자리에 없다 — 이미 소화됐거나 이미 취소됐다. */
  public static SongException commandConsumed(String detail) {
    return new SongException(ErrorCode.COMMAND_CONSUMED, detail);
  }

  /** 계약이 검증 사유로 거부했다 — 재시도가 영영 실패한다. 문면(회차 범위 형태 안내 포함)이 {@code detail}에 실린다. */
  public static SongException contractRejected(String detail) {
    return new SongException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 계약 접근이 장애로 실패했다 — 재시도가 곧 복구다. */
  public static SongException upstreamUnavailable(String detail) {
    return new SongException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
