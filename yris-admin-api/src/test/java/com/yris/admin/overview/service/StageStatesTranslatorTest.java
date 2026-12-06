package com.yris.admin.overview.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 단계 사전의 두 층 — <strong>바깥은 계약 어휘, 안쪽은 API 표기</strong>.
 *
 * <p>여기서 고정하는 것은 그 경계다. 단계 이름을 손대면 계약이 단계를 늘렸을 때 그 값이 조용히 사라지고, 수치 이름을 안 옮기면 화면이 읽는 이름과 어긋난다.
 */
class StageStatesTranslatorTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  private final StageStatesTranslator translator = new StageStatesTranslator(objectMapper);

  @Test
  @DisplayName("단계 이름은 그대로 두고 수치 이름만 옮긴다")
  void translatesInnerKeysOnly() {
    JsonNode translated =
        translate(
            """
            {"collect": {"status": "done", "unit_count": 2, "isolated_count": 0,
                         "succeeded_count": 2}}
            """);

    JsonNode collect = translated.get("collect");
    assertThat(translated.propertyNames()).containsExactly("collect");
    assertThat(collect.propertyNames())
        .containsExactly("status", "unitCount", "isolatedCount", "succeededCount");
    assertThat(collect.get("status").asString()).isEqualTo("done");
    assertThat(collect.get("unitCount").asInt()).isEqualTo(2);
    assertThat(collect.get("succeededCount").asInt()).isEqualTo(2);
  }

  /** 단계 이름에도 밑줄이 있다 — 그것까지 옮기면 계약이 말한 단계가 어드민에서 다른 이름이 된다. */
  @Test
  @DisplayName("밑줄이 든 단계 이름도 원문 그대로 남는다")
  void keepsStageSlugsUntouched() {
    JsonNode translated = translate("{\"mapping_validate\": {\"status\": \"pending\"}}");

    assertThat(translated.propertyNames()).containsExactly("mapping_validate");
  }

  /** 아는 수치만 골라 옮기지 않는다 — 계약이 수치를 더해도 같은 규칙으로 실려 나가야 한다. */
  @Test
  @DisplayName("계약에 없던 수치도 지어내지 않고 표기만 옮겨 통과시킨다")
  void carriesUnknownInnerKeys() {
    JsonNode translated =
        translate(
            "{\"score\": {\"status\": \"done\", \"retried_unit_count\": 3, \"note\": \"x\"}}");

    assertThat(translated.get("score").propertyNames())
        .containsExactly("status", "retriedUnitCount", "note");
    assertThat(translated.get("score").get("retriedUnitCount").asInt()).isEqualTo(3);
  }

  /** 모양이 계약과 달라도 실행 이력은 그려져야 한다 — 옮길 이름이 없다는 뜻일 뿐이다. */
  @Test
  @DisplayName("사전이 아니거나 단계 값이 객체가 아니면 받은 값을 그대로 돌려준다")
  void passesThroughNonObjects() {
    assertThat(translator.toApiKeys(null)).isNull();
    assertThat(translate("[1, 2]").isArray()).isTrue();
    assertThat(translate("{\"collect\": \"done\"}").get("collect").asString()).isEqualTo("done");
  }

  private JsonNode translate(String json) {
    return translator.toApiKeys(objectMapper.readTree(json));
  }
}
