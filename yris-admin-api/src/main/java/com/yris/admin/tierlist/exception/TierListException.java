package com.yris.admin.tierlist.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.UUID;

/** 티어리스트 설정(작품 풀·티어표·댓글·신고)이 내는 실패 전부 — 코드마다 클래스를 두지 않고 팩토리로 갈래를 연다. {@code detail}은 진단용 영문이다. */
public class TierListException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private TierListException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  public static TierListException invalidRequest(String detail) {
    return new TierListException(ErrorCode.INVALID_REQUEST, detail);
  }

  public static TierListException invalidQuery(String detail) {
    return new TierListException(ErrorCode.INVALID_QUERY, detail);
  }

  public static TierListException itemNotFound(long itemId) {
    return new TierListException(ErrorCode.TIER_ITEM_NOT_FOUND, "tier item %d".formatted(itemId));
  }

  public static TierListException commentNotFound(long commentId) {
    return new TierListException(
        ErrorCode.TIER_COMMENT_NOT_FOUND, "tier comment %d".formatted(commentId));
  }

  public static TierListException chatReportNotFound(UUID messageId) {
    return new TierListException(
        ErrorCode.TIER_CHAT_REPORT_NOT_FOUND, "tier chat report for message " + messageId);
  }

  public static TierListException boardNotFound(String boardId) {
    return new TierListException(ErrorCode.TIER_BOARD_NOT_FOUND, "tier board " + boardId);
  }

  public static TierListException orderMismatch(int expected, int given) {
    return new TierListException(
        ErrorCode.ORDER_MISMATCH,
        "itemIds must list every non-deleted item exactly once (%d items, got %d ids)"
            .formatted(expected, given));
  }

  public static TierListException animeNotFound(long animeId) {
    return new TierListException(ErrorCode.ANIME_NOT_FOUND, "anime %d".formatted(animeId));
  }

  public static TierListException coverUploadFailed(String detail) {
    return new TierListException(ErrorCode.COVER_UPLOAD_FAILED, detail);
  }
}
