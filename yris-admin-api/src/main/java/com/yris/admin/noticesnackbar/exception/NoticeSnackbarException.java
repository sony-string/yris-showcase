package com.yris.admin.noticesnackbar.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.Map;

/**
 * 설문 공지 스낵바(core-web #237)의 실패. {@code detail}은 진단용 영문이고 입력 원문을 싣지 않는다. 형식 위반은 어긴 칸 이름을 확장 필드
 * {@code field}로 싣는다 — 메인 배너와 같은 형식이라 화면이 그 입력란 옆에 사유를 붙인다.
 */
public class NoticeSnackbarException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private NoticeSnackbarException(
      ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /**
   * 본문 형식 위반(400 {@code invalid-request}). {@code field}는 {@code message}·{@code url}·{@code
   * enabled} 중 하나다.
   */
  public static NoticeSnackbarException invalidRequest(String field, String reason) {
    return new NoticeSnackbarException(
        ErrorCode.INVALID_REQUEST, "%s %s".formatted(field, reason), Map.of("field", field));
  }

  /** 켜려는데 저장된 문구나 주소가 비었다(409 {@code notice-snackbar-empty}). */
  public static NoticeSnackbarException empty() {
    return new NoticeSnackbarException(
        ErrorCode.NOTICE_SNACKBAR_EMPTY,
        "notice snackbar cannot be enabled while its message or url is empty",
        Map.of());
  }
}
