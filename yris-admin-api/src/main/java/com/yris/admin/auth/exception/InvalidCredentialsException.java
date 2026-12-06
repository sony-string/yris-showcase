package com.yris.admin.auth.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 로그인 실패.
 *
 * <p>아이디가 없는 경우와 비밀번호가 틀린 경우가 <strong>같은 예외 하나</strong>다. 분기마다 다른 예외나 다른 문구를 쓰면 응답이 아이디의 실존 여부를
 * 나르고, 그 순간 계정 목록을 밖에서 알아낼 수 있게 된다. 그래서 인자 없는 생성자만 두어 문구가 갈릴 자리를 없앤다.
 */
public class InvalidCredentialsException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private static final String DETAIL = "Invalid credentials.";

  public InvalidCredentialsException() {
    super(ErrorCode.INVALID_CREDENTIALS, DETAIL);
  }
}
