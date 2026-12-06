package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 티켓 없음·복호화/서명/만료/{@code purpose} 실패 — 401 {@code onboarding-ticket-invalid} (ARCH §5).
 *
 * <p>사유를 구분해 알려 주지 않는다 — FE의 대응이 "OAuth 재시도" 하나이고(ARCH §5), 구분해 주면 티켓의 내부 상태가 샌다.
 */
public class OnboardingTicketInvalidException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public OnboardingTicketInvalidException() {
    super(ErrorCode.ONBOARDING_TICKET_INVALID, "가입·재동의 티켓이 유효하지 않습니다.");
  }
}
