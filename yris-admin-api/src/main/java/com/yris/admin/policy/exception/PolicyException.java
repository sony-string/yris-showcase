package com.yris.admin.policy.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 약관·처리방침 관리가 내는 실패 전부(SPEC §3.2).
 *
 * <p>확장 필드를 싣지 않는다 — 화면은 슬러그로만 가른다(ARCH §5 FE 소비 관점). 코드마다 클래스를 두지 않는 것은 형제 도메인과 같다.
 */
public class PolicyException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private PolicyException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 모르는 {@code slug}. */
  public static PolicyException invalidRequest(String detail) {
    return new PolicyException(ErrorCode.INVALID_REQUEST, detail);
  }

  public static PolicyException versionNotFound(String detail) {
    return new PolicyException(ErrorCode.POLICY_VERSION_NOT_FOUND, detail);
  }

  public static PolicyException draftExists(String detail) {
    return new PolicyException(ErrorCode.POLICY_DRAFT_EXISTS, detail);
  }

  public static PolicyException versionPublished(String detail) {
    return new PolicyException(ErrorCode.POLICY_VERSION_PUBLISHED, detail);
  }

  public static PolicyException versionConflict(String detail) {
    return new PolicyException(ErrorCode.POLICY_VERSION_CONFLICT, detail);
  }

  public static PolicyException bodyMissing(String detail) {
    return new PolicyException(ErrorCode.POLICY_BODY_MISSING, detail);
  }
}
