package com.yris.admin.animemeta.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 작품 회차 메타 탭의 조회·교정·반영이 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 {@code AnimeException}과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라
 * 타입으로 갈릴 이유가 없고, 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여 준다.
 */
public class AnimeMetaException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private AnimeMetaException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 값·회차 번호·칸 이름이 형식을 어겼다. 어느 항목인지는 {@code detail}이 말한다. */
  public static AnimeMetaException invalidRequest(String detail) {
    return new AnimeMetaException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 작품이 서빙 축에 없다 — 시즌 표시 번호 조회·저장(ARCH-FDH-371 §5가 슬러그를 정했다). */
  public static AnimeMetaException animeNotFound(String detail) {
    return new AnimeMetaException(ErrorCode.ANIME_NOT_FOUND, detail);
  }

  /** 작품은 있는데 그 시즌이 서빙 축에 없다. */
  public static AnimeMetaException seasonNotFound(String detail) {
    return new AnimeMetaException(ErrorCode.SEASON_NOT_FOUND, detail);
  }

  /** 그 작품·회차·소스 항목이 계약 표면이나 서빙 축에 없다. */
  public static AnimeMetaException notFound(String detail) {
    return new AnimeMetaException(ErrorCode.NOT_FOUND, detail);
  }

  /** 계약이 검증 사유로 거부했다 — 재시도가 영영 실패한다. */
  public static AnimeMetaException contractRejected(String detail) {
    return new AnimeMetaException(ErrorCode.CONTRACT_REJECTED, detail);
  }

  /** 메타 게시 전이라 서빙 축에 회차 행이 없다 — 반영 실행을 열 수 없다. */
  public static AnimeMetaException metadataNotPublished(String detail) {
    return new AnimeMetaException(ErrorCode.METADATA_NOT_PUBLISHED, detail);
  }

  /**
   * 계약 호출이나 서빙 DB 접근이 장애로 실패했다 — 재시도가 복구다.
   *
   * <p>이중 쓰기의 뒤 단계에서 났다면 {@code detail}이 <strong>앞 단계는 이미 반영됐다</strong>는 사실을 나른다. 그 문장이 없으면 어드민은
   * 아무것도 저장되지 않은 줄 알고, 다시 조회했을 때 값이 갈려 보이는 이유를 알 수 없다.
   */
  public static AnimeMetaException upstreamUnavailable(String detail) {
    return new AnimeMetaException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }
}
