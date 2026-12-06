package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * RT 무효·블랙리스트 등재·재사용·탈퇴 계정 — 401 {@code refresh-rejected} (auth.md · ARCH §6 D-1).
 *
 * <p>{@code unauthenticated}와 갈라 두는 이유: FE의 공용 fetch 래퍼는 401을 보면 refresh를 한 번 시도하는데(auth.md FE 공통
 * 규칙), refresh 자체의 401까지 같은 코드면 재시도 루프가 된다. 이 코드는 "세션이 끝났다"는 뜻이다.
 */
public class RefreshRejectedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public RefreshRejectedException(String detail) {
    super(ErrorCode.REFRESH_REJECTED, detail);
  }
}
