package com.yris.admin.curation.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 큐레이션 도메인의 실패 — 코드마다 클래스를 두지 않고 팩토리로 갈래를 연다.
 *
 * <p>{@code detail}은 진단용 영문이다. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다.
 */
public class CurationException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private CurationException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  public static CurationException invalidRequest(String detail) {
    return new CurationException(ErrorCode.INVALID_REQUEST, detail);
  }

  public static CurationException notFound(String detail) {
    return new CurationException(ErrorCode.NOT_FOUND, detail);
  }

  public static CurationException slugConflict(String detail) {
    return new CurationException(ErrorCode.SLUG_CONFLICT, detail);
  }

  public static CurationException sectionPublished(String detail) {
    return new CurationException(ErrorCode.SECTION_PUBLISHED, detail);
  }
}
