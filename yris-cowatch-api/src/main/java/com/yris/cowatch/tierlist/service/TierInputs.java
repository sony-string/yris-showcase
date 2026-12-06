package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.id.UuidV7;
import java.time.Instant;
import java.util.regex.Pattern;

/** 티어표 입력 규칙 — ID 모양과 앞뒤 공백을 지운 글자 수(코드 포인트). */
final class TierInputs {

  private static final Pattern BOARD_ID = Pattern.compile("t_[0-9a-f]{32}");

  private TierInputs() {}

  /**
   * @return 티어표 ID 모양({@code t_} + 32자리 16진수)인지
   */
  static boolean isBoardId(String value) {
    return value != null && BOARD_ID.matcher(value).matches();
  }

  /** 모양이 틀린 티어표 ID는 없는 티어표다. */
  static String requireBoardId(String value) {
    if (!isBoardId(value)) {
      throw new TierException(TierErrorCode.BOARD_NOT_FOUND);
    }
    return value;
  }

  /**
   * @return 새 티어표 ID — {@code t_} + UUID v7 하이픈 뺀 32자
   */
  static String newBoardId(Instant now) {
    return "t_" + UuidV7.next(now).toString().replace("-", "");
  }

  /**
   * 앞뒤 공백을 지운 뒤 1~{@code max}자(코드 포인트)인 글.
   *
   * @param field detail에 싣는 칸 이름
   * @throws InvalidRequestException 없거나 비거나 길면
   */
  static String requireText(String raw, int max, String field) {
    String value = raw == null ? null : raw.strip();
    if (value == null || value.isEmpty() || codePoints(value) > max) {
      throw new InvalidRequestException(field + " 길이가 올바르지 않습니다");
    }
    return value;
  }

  static int codePoints(String value) {
    return value.codePointCount(0, value.length());
  }
}
