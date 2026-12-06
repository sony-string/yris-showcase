package com.yris.admin.review.service;

import com.yris.admin.review.exception.ReviewException;
import java.util.Collection;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 원천 사실에 넣는 새 값의 규칙 — 블록 뷰의 원천 사실 고치기와 사실 목록 고치기가 같은 판정을 쓴다.
 *
 * <p>사실은 영어로 저장되고 한국어 뷰는 그것을 번역해 만든다. 한국어 화면에서 지적하더라도 고쳐 넣는 값이 한국어면 번역문이 원천에 섞여 영어 뷰에 한국어가 나오고 재번역의
 * 입력도 오염된다. 그래서 한글이 섞인 값은 어느 경로로 와도 거절한다. 목록·객체 값은 안쪽 문자열까지 본다.
 */
final class SourceValueRules {

  /** 한글 음절·자모 — 원천 사실 값에 섞이면 안 되는 문자. */
  private static final Pattern HANGUL =
      Pattern.compile("[\\u1100-\\u11FF\\u3130-\\u318F\\uAC00-\\uD7A3]");

  private SourceValueRules() {}

  /**
   * 새 값에 한글이 있으면 거절한다.
   *
   * @param fields 필드 이름 → 새 값
   * @param location 거절 문면에 실을 필드 위치 접두(예: {@code correctedFields})
   * @throws ReviewException 한글이 섞인 값이 있으면 {@code invalid-request}
   */
  static void requireNoHangul(Map<String, ?> fields, String location) {
    fields.forEach(
        (name, value) -> {
          if (containsHangul(value)) {
            throw ReviewException.invalidRequest(
                "source correction values must be English — Hangul found in %s.%s"
                    .formatted(location, name));
          }
        });
  }

  /** 값 하나에 한글이 있는가 — 목록·객체는 안쪽까지 본다. */
  static boolean containsHangul(Object value) {
    if (value instanceof String text) {
      return HANGUL.matcher(text).find();
    }
    if (value instanceof Map<?, ?> map) {
      return map.values().stream().anyMatch(SourceValueRules::containsHangul);
    }
    if (value instanceof Collection<?> items) {
      return items.stream().anyMatch(SourceValueRules::containsHangul);
    }
    return false;
  }
}
