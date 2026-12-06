package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 시스템 계정 첫 RT를 줄 수 없다 — 404 {@code system-account-not-found} (SPEC-FDH-336-core-be §3.2).
 *
 * <p>행이 없는 경우뿐 아니라 <b>회원 계정이거나 지운 시스템 계정인</b> 경우도 여기로 모은다. 본문은 세 사유 모두 같은 고정 문구이고, 어느 쪽인지는 발급 서비스가
 * 서버 로그에만 남긴다.
 */
public class SystemAccountNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public SystemAccountNotFoundException() {
    super(ErrorCode.SYSTEM_ACCOUNT_NOT_FOUND, "시스템 계정을 찾을 수 없습니다.");
  }
}
