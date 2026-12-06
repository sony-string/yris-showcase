package com.yris.admin.banner.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.Map;

/**
 * 메인 공지 배너의 실패. {@code detail}은 진단용 영문이고, 형식 위반은 처음 어긴 칸 이름을 확장 필드 {@code field}로 싣는다 — 화면이 그 입력란
 * 옆에 사유를 붙인다.
 *
 * <p>배너를 골라 넣는 이벤트 목록(core-web #179)도 같은 형식으로 낸다({@code field} 예: {@code items[0].bannerId}).
 */
public class MainBannerException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private MainBannerException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 본문·경로 형식 위반. {@code field}는 어긴 칸 경로다(예: {@code linkUrl}·{@code addToSlots[0].lang}). */
  public static MainBannerException invalidRequest(String field, String reason) {
    return new MainBannerException(
        ErrorCode.INVALID_REQUEST, "%s %s".formatted(field, reason), Map.of("field", field));
  }

  public static MainBannerException notFound(long bannerId) {
    return new MainBannerException(
        ErrorCode.NOT_FOUND, "main banner %d not found".formatted(bannerId), Map.of());
  }

  public static MainBannerException notEditable(long bannerId) {
    return new MainBannerException(
        ErrorCode.BANNER_NOT_EDITABLE,
        "main banner %d is the co-watch top room and cannot be edited or deleted"
            .formatted(bannerId),
        Map.of());
  }

  public static MainBannerException uploadFailed(String detail) {
    return new MainBannerException(ErrorCode.COVER_UPLOAD_FAILED, detail, Map.of());
  }
}
