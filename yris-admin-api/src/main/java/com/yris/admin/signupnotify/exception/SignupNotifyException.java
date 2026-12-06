package com.yris.admin.signupnotify.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/** 회원가입 Slack 알림 스위치 변경이 내는 실패. */
public class SignupNotifyException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private SignupNotifyException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  public static SignupNotifyException invalidRequest(String detail) {
    return new SignupNotifyException(ErrorCode.INVALID_REQUEST, detail);
  }
}
