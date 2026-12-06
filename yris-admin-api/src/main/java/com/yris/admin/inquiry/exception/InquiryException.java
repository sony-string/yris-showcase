package com.yris.admin.inquiry.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.HashMap;
import java.util.Map;

/**
 * 문의 조회·처리가 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 것은 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나라 타입으로 갈릴 이유가 없다.
 */
public class InquiryException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private InquiryException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private InquiryException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 요청 본문이 형식·허용 범위를 벗어났다 — 어휘 밖 상태, 자리에 맞지 않는 메모. */
  public static InquiryException invalidRequest(String detail) {
    return new InquiryException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 조회 파라미터가 형식·허용 범위를 벗어났다 — 없는 카테고리, 어휘 밖 상태, 페이지 인자. */
  public static InquiryException invalidQuery(String detail) {
    return new InquiryException(ErrorCode.INVALID_QUERY, detail);
  }

  /** 그 문의가 없다. */
  public static InquiryException notFound(String detail) {
    return new InquiryException(ErrorCode.INQUIRY_NOT_FOUND, detail);
  }

  /**
   * 허용되지 않는 전환 — 현재 상태와 담당자를 확장 필드로 함께 낸다.
   *
   * <p>담당자가 없는 상태(접수)에서도 키를 싣는다. 값이 {@code null}로 나가는 것과 키가 사라지는 것은 화면 입장에서 다르다 — 키가 없으면 「담당자 정보를 못
   * 받았다」와 「담당자가 아직 없다」를 가릴 수 없다.
   */
  public static InquiryException statusConflict(
      String detail, String currentStatus, String assigneeAdminId) {
    Map<String, Object> properties = new HashMap<>();
    properties.put("currentStatus", currentStatus);
    properties.put("assigneeAdminId", assigneeAdminId);
    return new InquiryException(ErrorCode.INQUIRY_STATUS_CONFLICT, detail, properties);
  }
}
