package com.yris.core.users.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 같은 소셜 계정의 활성 계정이 이미 있다 — 409 {@code already-registered} (ARCH §5).
 *
 * <p>티켓 재사용(케이스 11)과 동시 가입 경합(케이스 26)이 같은 응답으로 모인다. 앞의 것은 조회 검사가, 뒤의 것은 부분 유니크 인덱스가 잡는다 — 두 경로가 같은
 * 예외로 수렴하므로 FE는 "로그인 재시도" 한 가지만 안내하면 된다.
 */
public class AlreadyRegisteredException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public AlreadyRegisteredException(String detail) {
    super(ErrorCode.ALREADY_REGISTERED, detail);
  }
}
