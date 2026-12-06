package com.yris.core.inquiry.dto.api.external.request;

/**
 * 접수 본문 문자열의 공통 정규화 — 앞뒤 공백을 걷고, 남은 것이 없으면 값이 없는 것으로 본다.
 *
 * <p>변형마다 되풀이하지 않으려고 한 곳에 둔다. 검증 전에 정규화하는 것이 요점이다: {@code " "}를 그대로 두면 길이 검증을 통과해 공백만 든 문의가 저장되고,
 * 선택 필드에서는 「입력했지만 비어 있음」이라는 제3 상태가 생긴다.
 */
final class SubmissionText {

  private SubmissionText() {}

  static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
