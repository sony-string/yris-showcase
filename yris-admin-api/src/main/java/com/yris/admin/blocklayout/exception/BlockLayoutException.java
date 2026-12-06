package com.yris.admin.blocklayout.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 노출 설정이 거절하는 실패 4종.
 *
 * <p>{@code detail}에 무엇이 어긋났는지를 진단용 영문으로 담는다. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다.
 */
public class BlockLayoutException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 거부된 블록 종류를 싣는 확장 필드 이름 — 화면이 그 목록을 그대로 표시한다. */
  private static final String BLOCK_TYPES_PROPERTY = "blockTypes";

  private BlockLayoutException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private BlockLayoutException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /**
   * 요청 본문·파라미터가 형식이나 허용 범위를 벗어났다.
   *
   * @param detail 무엇이 어긋났는지를 적은 진단용 영문. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다
   */
  public static BlockLayoutException invalidRequest(String detail) {
    return new BlockLayoutException(ErrorCode.INVALID_REQUEST, detail);
  }

  /**
   * 그 작품이 없다.
   *
   * @param animeId 요청 경로가 가리킨 작품 식별자
   */
  public static BlockLayoutException animeNotFound(long animeId) {
    return new BlockLayoutException(
        ErrorCode.ANIME_NOT_FOUND, "anime %d does not exist".formatted(animeId));
  }

  /**
   * 그 회차가 없거나 요청한 작품에 속하지 않는다 — 둘을 구분해 답하지 않는다.
   *
   * <p>구분하면 응답이 「그 회차 번호는 실재한다」는 사실을 남의 작품에 대해 흘린다.
   */
  public static BlockLayoutException episodeNotFound(long animeId, long episodeId) {
    return new BlockLayoutException(
        ErrorCode.EPISODE_NOT_FOUND,
        "episode %d does not belong to anime %d".formatted(episodeId, animeId));
  }

  /**
   * 아직 생성되지 않은 블록이 요청에 들어 있다.
   *
   * <p>거부된 블록 종류를 확장 필드로 함께 내린다. 화면은 여러 블록을 한 번에 반영하므로, 「무언가 안 됐다」만으로는 어느 줄을 고쳐야 하는지 사람이 알 수 없다.
   *
   * @param blockTypes 아직 만들어지지 않은 블록의 계약 문자열. {@code blockTypes} 확장 필드로 그대로 실린다
   */
  public static BlockLayoutException blockNotGenerated(List<String> blockTypes) {
    return new BlockLayoutException(
        ErrorCode.BLOCK_NOT_GENERATED,
        "blocks not generated yet: %s".formatted(String.join(", ", blockTypes)),
        Map.of(BLOCK_TYPES_PROPERTY, List.copyOf(blockTypes)));
  }
}
