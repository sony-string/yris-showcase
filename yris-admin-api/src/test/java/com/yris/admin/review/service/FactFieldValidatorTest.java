package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.review.exception.ReviewException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 필드 규칙 대조 — 값 종류마다 받는 값의 경계.
 *
 * <p>규칙 표는 파이프라인 소화기가 받는 값과 같은 표다. 여기서 넓게 받으면 소화 때 실패하는 명령이 큐에 쌓이고, 좁게 받으면 정상 값이 화면에서 막힌다.
 */
class FactFieldValidatorTest {

  private static final String RELATION = "characters.0.relations.2";

  private final ObjectMapper objectMapper = new ObjectMapper();

  private final List<DeltaFieldRuleView> rules =
      List.of(
          rule("characters.relations", "description", "text", true, false, List.of(), null, null),
          rule("characters.relations", "note", "text", true, true, List.of(), null, null),
          rule(
              "characters.relations",
              "lineTag",
              "closed_one",
              true,
              false,
              List.of("Affinity", "Hostility"),
              null,
              null),
          rule(
              "characters.relations",
              "typeTag",
              "closed_many",
              true,
              false,
              List.of("friend", "family"),
              1,
              null),
          rule("characters", "groupTag", "text_list", true, true, List.of(), null, 2),
          rule("characters", "hidden", "flag", true, false, List.of(), null, null),
          rule(
              "characters.relations",
              "characterEntityId",
              "ref",
              false,
              false,
              List.of(),
              null,
              null));

  @Test
  @DisplayName("규칙 안 값은 통과한다 — 숫자 마디는 규칙 키에서 빠진다")
  void acceptsValuesWithinRules() {
    assertThatCode(
            () ->
                FactFieldValidator.validate(
                    rules,
                    RELATION,
                    Map.of(
                        "description", node("\"Friend\""),
                        "note", node("\"\""),
                        "lineTag", node("\"Hostility\""),
                        "typeTag", node("[\"friend\", \"family\"]"))))
        .doesNotThrowAnyException();
    assertThatCode(
            () ->
                FactFieldValidator.validate(
                    rules,
                    "characters.0",
                    Map.of("groupTag", node("[\"A\", \"B\"]"), "hidden", node("true"))))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"description\": \" \"}",
        "{\"description\": 3}",
        "{\"lineTag\": \"Love\"}",
        "{\"typeTag\": \"friend\"}",
        "{\"typeTag\": []}",
        "{\"typeTag\": [\"friend\", \"friend\"]}",
        "{\"typeTag\": [\"rival\"]}",
        "{\"characterEntityId\": \"x\"}",
        "{\"unknown\": \"x\"}"
      })
  @DisplayName("규칙 밖 값·고칠 수 없는 종류·규칙 없는 필드는 field-not-editable이다")
  void rejectsOutsideRules(String fields) {
    Map<String, JsonNode> parsed = new LinkedHashMap<>();
    node(fields).properties().forEach(entry -> parsed.put(entry.getKey(), entry.getValue()));

    assertThatThrownBy(() -> FactFieldValidator.validate(rules, RELATION, parsed))
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.FIELD_NOT_EDITABLE));
  }

  @Test
  @DisplayName("글 목록은 개수 상한·문자열 원소를, 참거짓은 불리언만 받는다")
  void listAndFlagBounds() {
    assertThatThrownBy(
            () ->
                FactFieldValidator.validate(
                    rules, "characters.0", Map.of("groupTag", node("[\"A\", \"B\", \"C\"]"))))
        .isInstanceOf(ReviewException.class);
    assertThatThrownBy(
            () ->
                FactFieldValidator.validate(rules, "characters.0", Map.of("groupTag", node("[1]"))))
        .isInstanceOf(ReviewException.class);
    assertThatThrownBy(
            () ->
                FactFieldValidator.validate(
                    rules, "characters.0", Map.of("hidden", node("\"true\""))))
        .isInstanceOf(ReviewException.class);
  }

  private JsonNode node(String raw) {
    return objectMapper.readTree(raw);
  }

  private static DeltaFieldRuleView rule(
      String itemPath,
      String field,
      String valueKind,
      boolean editable,
      boolean allowEmpty,
      List<String> allowedValues,
      Integer minItems,
      Integer maxItems) {
    DeltaFieldRuleView rule = mock(DeltaFieldRuleView.class);
    when(rule.getItemPath()).thenReturn(itemPath);
    when(rule.getField()).thenReturn(field);
    when(rule.getValueKind()).thenReturn(valueKind);
    when(rule.isEditable()).thenReturn(editable);
    when(rule.isAllowEmpty()).thenReturn(allowEmpty);
    when(rule.getAllowedValues()).thenReturn(allowedValues);
    when(rule.getMinItems()).thenReturn(minItems);
    when(rule.getMaxItems()).thenReturn(maxItems);
    return rule;
  }
}
