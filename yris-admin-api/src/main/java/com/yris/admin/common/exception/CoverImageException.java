package com.yris.admin.common.exception;

import java.io.Serial;

/**
 * 커버 파일 검사 실패 — 가이드 커버와 같이보기 커버가 같은 검사기({@code CoverImageValidator})와 같은 슬러그를 쓴다(SD-25).
 *
 * <p>검사기가 공용 자리({@code common/image})로 옮기면서 실패도 공용 예외가 됐다. 도메인 예외를 쓰면 공용 코드가 도메인을 역참조한다.
 */
public class CoverImageException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private CoverImageException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 파일 파트 자체가 없다. {@code detail}이 항목 이름 그 자체다(화면이 그 항목 옆에 사유를 붙인다). */
  public static CoverImageException missingFile() {
    return new CoverImageException(ErrorCode.MISSING_REQUIRED_FIELD, "file");
  }

  /** 허용 형식(JPEG·PNG·WebP)이 아니거나 크기 상한을 넘는다. */
  public static CoverImageException invalidFile(String detail) {
    return new CoverImageException(ErrorCode.INVALID_COVER_FILE, detail);
  }
}
