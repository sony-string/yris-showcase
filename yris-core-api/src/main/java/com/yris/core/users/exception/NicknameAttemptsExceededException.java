package com.yris.core.users.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 닉네임 저장의 거절 시도 한도에 걸렸다 — 429 {@code nickname-attempts-exceeded}.
 *
 * <p>다시 시도할 수 있는 시각을 확장 필드 {@code nextAttemptAt}에 ISO-8601 UTC 문자열로 싣는다(예 {@code
 * "2026-10-22T03:00:00Z"}). 12시간 제한의 {@code nextChangeAt}과 같은 형식이다. 값은 거절 횟수 키가 사라지는 시각을 초로 올린 것이라
 * 초 아래 자리가 붙지 않는다 — 그 시각에 다시 보내면 키가 이미 없다. {@code Retry-After} 헤더는 싣지 않는다(12시간 제한과 같다).
 */
public class NicknameAttemptsExceededException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "닉네임 저장이 여러 번 거절됐어요. 잠시 후 다시 시도해 주세요.";

  private final Instant nextAttemptAt;

  public NicknameAttemptsExceededException(Instant nextAttemptAt) {
    super(ErrorCode.NICKNAME_ATTEMPTS_EXCEEDED, DETAIL);
    this.nextAttemptAt = nextAttemptAt;
  }

  public Instant nextAttemptAt() {
    return nextAttemptAt;
  }

  @Override
  public Map<String, Object> extensions() {
    return Map.of("nextAttemptAt", DateTimeFormatter.ISO_INSTANT.format(nextAttemptAt));
  }
}
