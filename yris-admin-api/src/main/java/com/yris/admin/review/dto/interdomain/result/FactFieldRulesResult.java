package com.yris.admin.review.dto.interdomain.result;

import java.util.List;

/**
 * 사실 필드 규칙 전량 — 블록 순서, 블록 안에서는 정렬 순서.
 *
 * @param blocks 블록마다 그 필드 규칙
 */
public record FactFieldRulesResult(List<Block> blocks) {

  public FactFieldRulesResult {
    blocks = blocks == null ? List.of() : List.copyOf(blocks);
  }

  /**
   * 블록 하나.
   *
   * @param blockType 블록 종류
   * @param fields 필드 규칙
   */
  public record Block(String blockType, List<Field> fields) {}

  /**
   * 필드 규칙 하나.
   *
   * @param itemPath 숫자 마디를 뺀 항목 경로
   * @param field 필드 이름
   * @param valueKind 값 종류
   * @param editable 고칠 수 있는 종류인가
   * @param allowedValues 닫힌 값과 그 한국어 이름표
   * @param allowEmpty 빈 값을 받는가
   * @param minItems 하한. 없으면 {@code null}
   * @param maxItems 상한. 없으면 {@code null}
   * @param topic 주제어 칸인가
   * @param labelKo 한국어 필드 이름표. 없으면 {@code null}
   */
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

  /**
   * 닫힌 값 하나.
   *
   * @param value 계약 값
   * @param labelKo 한국어 이름표
   */
  public record AllowedValue(String value, String labelKo) {}
}
