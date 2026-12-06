package com.yris.core.users.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 닉네임 AI 판정을 받지 못해 저장을 막았다 — 503 {@code nickname-check-unavailable}.
 *
 * <p>문구를 상수로 박는 이유는 {@link NicknameRejectedException}과 같다. 실패 원인(시간 초과·상태 코드 등)을 본문에 싣지 않는다 — 원인은
 * 서버 로그 몫이고, 외부 서비스 오류 본문에는 키 일부가 실려 올 수 있다.
 */
public class NicknameCheckUnavailableException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "지금은 닉네임을 확인할 수 없어요. 잠시 후 다시 시도해 주세요.";

  public NicknameCheckUnavailableException() {
    super(ErrorCode.NICKNAME_CHECK_UNAVAILABLE, DETAIL);
  }
}
