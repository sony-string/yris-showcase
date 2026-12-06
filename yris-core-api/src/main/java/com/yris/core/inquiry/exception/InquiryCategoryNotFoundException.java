package com.yris.core.inquiry.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 폼 정의를 요청한 카테고리를 줄 수 없음 — 404.
 *
 * <p>메시지에 slug 를 싣지 않는다. 없는 slug·숨긴 slug·비회원에게 닫힌 slug 의 응답이 <b>본문까지 똑같아야</b> 숨김과 개방 여부가 응답으로 새지
 * 않는다. 실제 사유가 필요하면 서버 로그에서 찾는다.
 */
public class InquiryCategoryNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public InquiryCategoryNotFoundException() {
    super(ErrorCode.INQUIRY_CATEGORY_NOT_FOUND, "문의 카테고리를 찾을 수 없습니다.");
  }
}
