package com.yris.admin.guiderequest.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/** 가이드 요청 조회가 내는 실패. 지금은 조회 파라미터 위반 하나뿐이다. */
public class GuideRequestException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private GuideRequestException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 상태 필터·정렬 값이 어휘 밖이다. */
  public static GuideRequestException invalidQuery(String detail) {
    return new GuideRequestException(ErrorCode.INVALID_QUERY, detail);
  }
}
