package com.yris.admin.review.dto.api.external.response;

import java.util.List;

/**
 * 사실 필드 규칙 전량 — 블록 순서, 블록 안에서는 정렬 순서.
 *
 * @param blocks 블록마다 그 필드 규칙
 */
public record FactFieldRulesResponse(List<Block> blocks) {

  /** 블록 하나. */
  public record Block(String blockType, List<Field> fields) {}

  /** 필드 규칙 하나. */
  public record Field(
      String itemPath,
      String field,
      String valueKind,
      boolean editable,
      List<AllowedValue> allowedValues,
      boolean allowEmpty,
      Integer minItems,
      Integer maxItems,
      boolean topic,
      String labelKo) {}

  /** 닫힌 값 하나. */
  public record AllowedValue(String value, String labelKo) {}
}
