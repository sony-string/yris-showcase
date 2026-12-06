package com.yris.admin.dashboard.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 대시보드 조회가 거절하는 실패.
 *
 * <p>조회 전용 화면이라 거절 사유가 파라미터 형식 하나뿐이다 — 대상 부재가 없고(컬렉션 조회다), 범위 밖 페이지도 빈 목록으로 답하는 정상 응답이다.
 *
 * <p>{@code detail}에 무엇이 어긋났는지를 진단용 영문으로 담는다. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다.
 */
public class DashboardException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private DashboardException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 조회 파라미터가 형식·허용 범위를 벗어났다. */
  public static DashboardException invalidQuery(String detail) {
    return new DashboardException(ErrorCode.INVALID_QUERY, detail);
  }
}
