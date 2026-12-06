package com.yris.core.users.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 닉네임 판정이 차단했다 — 422 {@code nickname-rejected}.
 *
 * <p>문구를 생성자로 받지 않고 상수로 박는다. 걸린 낱말·구간을 응답에 싣지 않는 것이 이 계약의 요점인데(알려 주면 우회 표기를 찾는 탐침이 된다), 문구를 인자로 열어
 * 두면 호출부가 그 값을 detail에 끼워 넣는 것을 막을 수단이 없다.
 */
public class NicknameRejectedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "다른 이름을 골라 주세요.";

  public NicknameRejectedException() {
    super(ErrorCode.NICKNAME_REJECTED, DETAIL);
  }
}
