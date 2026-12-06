package com.yris.core.users.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 닉네임 변경 12시간 제한에 걸렸다 — 429 {@code nickname-change-cooldown}.
 *
 * <p>다시 바꿀 수 있는 시각을 확장 필드 {@code nextChangeAt}에 ISO-8601 UTC 문자열로 싣는다(예 {@code
 * "2026-10-18T03:00:00Z"}). 화면과 맞춘 이름·형식이다. 객체가 아니라 문자열로 넣는 것은 직렬화 설정에 따라 숫자 타임스탬프로 바뀌는 일을 막기 위해서다.
 *
 * <p>값은 마지막 변경 시각 + 12시간이고, 마지막 변경 시각을 초 단위로 내려 저장하므로 초 아래 자리가 붙지 않는다.
 */
public class NicknameChangeCooldownException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "닉네임은 12시간에 한 번 바꿀 수 있어요.";

  private final Instant nextChangeAt;

  public NicknameChangeCooldownException(Instant nextChangeAt) {
    super(ErrorCode.NICKNAME_CHANGE_COOLDOWN, DETAIL);
    this.nextChangeAt = nextChangeAt;
  }

  public Instant nextChangeAt() {
    return nextChangeAt;
  }

  @Override
  public Map<String, Object> extensions() {
    return Map.of("nextChangeAt", DateTimeFormatter.ISO_INSTANT.format(nextChangeAt));
  }
}
