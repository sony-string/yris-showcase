package com.yris.core.inquiry.dto.interdomain.result;

import java.util.List;

/** 폼 정의 — 필드 순서가 화면 순서다. */
public record InquiryFormResult(String slug, List<Field> fields) {

  /**
   * 필드 하나.
   *
   * @param maxLength 길이 상한이 없는 입력이면 {@code null}
   * @param options 고르는 입력이 아니면 {@code null}
   */
  public record Field(
      String name, String kind, boolean required, Integer maxLength, List<String> options) {}
}
