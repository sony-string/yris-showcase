package com.yris.admin.nicknameai.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 닉네임 AI 판정 설정(기준값·거절 시도 한도) 조회·변경이 내는 실패 전부.
 *
 * <p>{@code detail}은 진단용 영문이다. 화면은 슬러그로 문구를 고른다. 저장소 실패는 예외 클래스 이름만 싣는다 — 원 메시지에는 접속 주소 같은 내부 사실이
 * 섞인다. 두 설정의 Redis 실패는 같은 슬러그이고 {@code detail}의 머리({@code threshold store}·{@code attempt limit
 * store})로 갈린다.
 */
public class NicknameAiException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private NicknameAiException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 본문 칸이 규칙을 어겼다. {@code field}는 처음 어긴 칸 이름이다. */
  public static NicknameAiException invalidThreshold(String field) {
    return new NicknameAiException(
        ErrorCode.INVALID_REQUEST,
        "%s must be a number from 0 to 1 with at most 2 decimal places".formatted(field));
  }

  /** 기준값 해시 Redis 읽기·쓰기 실패 — 예외 클래스 이름만 싣는다. */
  public static NicknameAiException storeUnavailable(String exceptionClass) {
    return new NicknameAiException(
        ErrorCode.UPSTREAM_UNAVAILABLE, "threshold store unavailable: " + exceptionClass);
  }

  /**
   * 거절 시도 한도 본문 칸이 규칙을 어겼다 — JSON 정수 리터럴이 아니거나 범위 밖. {@code field}는 처음 어긴 칸 이름이다.
   *
   * @param min 그 칸의 하한
   * @param max 그 칸의 상한
   */
  public static NicknameAiException invalidAttemptLimit(String field, int min, int max) {
    return new NicknameAiException(
        ErrorCode.INVALID_REQUEST,
        "%s must be an integer from %d to %d".formatted(field, min, max));
  }

  /** 거절 시도 한도 해시 Redis 읽기·쓰기 실패 — 예외 클래스 이름만 싣는다. */
  public static NicknameAiException attemptLimitStoreUnavailable(String exceptionClass) {
    return new NicknameAiException(
        ErrorCode.UPSTREAM_UNAVAILABLE, "attempt limit store unavailable: " + exceptionClass);
  }

  /** 기록({@code yris_admin}) 연결·쓰기·커밋 실패 — 예외 클래스 이름만 싣는다. */
  public static NicknameAiException databaseUnavailable(String exceptionClass) {
    return new NicknameAiException(
        ErrorCode.UPSTREAM_UNAVAILABLE, "database unavailable: " + exceptionClass);
  }
}
