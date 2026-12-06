package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.review.exception.ReviewException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 사실 목록 고치기의 필드 규칙 대조 — 블록·항목 경로·필드마다 값 종류와 허용 값.
 *
 * <p>규칙은 파이프라인 소화기가 받는 값과 같은 표에서 온다. 여기서 먼저 막는 것은 소화 때 실패하는 명령이 큐에 쌓여 «소화 실패»로 늦게 드러나지 않게 하기 위해서다.
 * 참조·항목 배열·코드 소유 칸처럼 고칠 수 없는 종류는 규칙이 있어도 거절한다(규칙 표의 고칠 수 있음 깃발).
 */
final class FactFieldValidator {

  private static final String TEXT = "text";
  private static final String TEXT_LIST = "text_list";
  private static final String CLOSED_ONE = "closed_one";
  private static final String CLOSED_MANY = "closed_many";
  private static final String FLAG = "flag";

  private FactFieldValidator() {}

  /**
   * 대조한다.
   *
   * @param rules 그 블록의 필드 규칙 전부
   * @param path 사실 안 경로(숫자 마디 포함) — 규칙 키는 숫자 마디를 뺀 값이다
   * @param fields 남은(바뀐) 필드 → 새 값
   * @throws ReviewException 규칙이 없거나 고칠 수 없는 종류이거나 값이 규칙 밖이면 {@code field-not-editable}
   */
  static void validate(List<DeltaFieldRuleView> rules, String path, Map<String, JsonNode> fields) {
    String itemPath = FactItemBounds.schemaPath(path);
    fields.forEach(
        (field, value) -> {
          DeltaFieldRuleView rule =
              rules.stream()
                  .filter(
                      candidate ->
                          candidate.getItemPath().equals(itemPath)
                              && candidate.getField().equals(field))
                  .findFirst()
                  .orElseThrow(
                      () ->
                          ReviewException.fieldNotEditable(
                              "no field rule for %s at item path '%s'".formatted(field, itemPath)));
          if (!rule.isEditable()) {
            throw ReviewException.fieldNotEditable(
                "field %s (%s) cannot be corrected from the fact list"
                    .formatted(field, rule.getValueKind()));
          }
          String violation = violation(rule, value);
          if (violation != null) {
            throw ReviewException.fieldNotEditable(
                "%s at '%s': %s".formatted(field, path, violation));
          }
        });
  }

  /** 값이 규칙 밖이면 그 까닭, 안이면 {@code null}. */
  private static String violation(DeltaFieldRuleView rule, JsonNode value) {
    return switch (rule.getValueKind()) {
      case TEXT -> {
        if (value == null || !value.isString()) {
          yield "must be a string";
        }
        yield value.stringValue().isBlank() && !rule.isAllowEmpty() ? "must not be empty" : null;
      }
      case TEXT_LIST -> {
        if (value == null || !value.isArray()) {
          yield "must be an array of strings";
        }
        for (JsonNode element : value) {
          if (!element.isString()) {
            yield "must be an array of strings";
          }
        }
        yield countViolation(rule, value.size());
      }
      case CLOSED_ONE ->
          value != null && value.isString() && rule.getAllowedValues().contains(value.stringValue())
              ? null
              : "must be one of " + rule.getAllowedValues();
      case CLOSED_MANY -> {
        if (value == null || !value.isArray()) {
          yield "must be an array of " + rule.getAllowedValues();
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode element : value) {
          if (!element.isString() || !rule.getAllowedValues().contains(element.stringValue())) {
            yield "must be an array of " + rule.getAllowedValues();
          }
          if (!seen.add(element.stringValue())) {
            yield "must not repeat " + element.stringValue();
          }
        }
        yield countViolation(rule, value.size());
      }
      case FLAG -> value != null && value.isBoolean() ? null : "must be true or false";
      default -> "value kind " + rule.getValueKind() + " cannot be corrected";
    };
  }

  private static String countViolation(DeltaFieldRuleView rule, int count) {
    if (rule.getMinItems() != null && count < rule.getMinItems()) {
      return "must have at least %d items".formatted(rule.getMinItems());
    }
    if (rule.getMaxItems() != null && count > rule.getMaxItems()) {
      return "must have at most %d items".formatted(rule.getMaxItems());
    }
    return null;
  }
}
