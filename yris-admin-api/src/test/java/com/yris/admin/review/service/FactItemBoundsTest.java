package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.contract.SourceFactScope;
import com.yris.admin.review.service.FactItemBounds.Bound;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 항목 삭제 하한 — 목록이 지우기 버튼을 닫는 항목과 쓰기가 하한으로 거절하는 항목이 같은 판정에서 나온다.
 *
 * <p>남는 수를 실효 원소 수로 세는 것이 요점이다. 형제 원소의 삭제가 이미 대기 중이면 지금 원소 수가 하한 위여도 이 원소를 지우면 하한 아래가 된다. 그 대기 삭제의
 * 지문이 어긋났으면 소화가 실패할 명령이라 세지 않는다.
 */
class FactItemBoundsTest {

  private static final List<Bound> ABILITY_BOUNDS = List.of(new Bound("", "rows", 1));
  private static final List<Bound> GRAPH_BOUNDS =
      List.of(new Bound("", "characters", 1), new Bound("characters", "relations", 0));

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  @DisplayName("하한 1인 배열에서 원소 둘이면 어느 쪽도 지울 수 있고, 하나면 그 하나는 못 지운다")
  void boundOfOne() {
    assertThat(FactItemBounds.nonRemovable(rows(2), digests(2), ABILITY_BOUNDS, List.of()))
        .isEmpty();
    assertThat(FactItemBounds.nonRemovable(rows(1), digests(1), ABILITY_BOUNDS, List.of()))
        .containsExactly("rows.0");
  }

  @Test
  @DisplayName("하한이 없는 배열은 마지막 원소도 지울 수 있다 — 하위 배열의 숫자 마디는 규칙 키에서 빠진다")
  void unboundedArrayAllowsLastElement() {
    JsonNode payload =
        json(
            "{\"characters\": [{\"entityId\": \"c\", \"relations\": [{\"characterEntityId\": \"d\"}]}]}");

    assertThat(
            FactItemBounds.nonRemovable(
                payload, Map.of("characters.0", "c0", "characters.0.relations.0", "r0"),
                GRAPH_BOUNDS, List.of()))
        .containsExactly("characters.0");
  }

  @Test
  @DisplayName("형제 원소의 삭제가 대기 중이면 남은 원소는 못 지운다 — 대기 중인 그 원소 자신은 막지 않는다")
  void pendingSiblingRemovalCounts() {
    SourceFactScope pending = removal("rows.0", "d0");

    assertThat(FactItemBounds.nonRemovable(rows(2), digests(2), ABILITY_BOUNDS, List.of(pending)))
        .containsExactly("rows.1");
  }

  @Test
  @DisplayName("지문이 어긋난 대기 삭제는 원소를 지우지 못하므로 세지 않는다")
  void staleDigestDoesNotCount() {
    SourceFactScope stale = removal("rows.0", "old");

    assertThat(FactItemBounds.nonRemovable(rows(2), digests(2), ABILITY_BOUNDS, List.of(stale)))
        .isEmpty();
  }

  @Test
  @DisplayName("같은 원소의 대기 삭제가 둘이어도 한 번만 센다")
  void duplicatePendingCountsOnce() {
    List<SourceFactScope> pending = List.of(removal("rows.0", "d0"), removal("rows.0", "d0"));

    assertThat(FactItemBounds.nonRemovable(rows(3), digests(3), ABILITY_BOUNDS, pending)).isEmpty();
  }

  @Test
  @DisplayName("경로 도우미 — 숫자 마디를 뺀 규칙 키, 부모 경로")
  void pathHelpers() {
    assertThat(FactItemBounds.schemaPath("battle.0.sides.1.forces.2"))
        .isEqualTo("battle.sides.forces");
    assertThat(FactItemBounds.schemaPath("")).isEmpty();
    assertThat(FactItemBounds.parentOf("rows.1")).isEqualTo("rows");
    assertThat(FactItemBounds.parentOf("rows")).isEmpty();
  }

  private JsonNode rows(int count) {
    StringBuilder rows = new StringBuilder("{\"rows\": [");
    for (int index = 0; index < count; index++) {
      rows.append(index == 0 ? "" : ", ").append("{\"name\": \"r").append(index).append("\"}");
    }
    return json(rows.append("]}").toString());
  }

  private static Map<String, String> digests(int count) {
    Map<String, String> digests = new HashMap<>();
    for (int index = 0; index < count; index++) {
      digests.put("rows." + index, "d" + index);
    }
    return digests;
  }

  private SourceFactScope removal(String path, String digest) {
    return SourceFactScope.parse(
            objectMapper,
            "delta_correct",
            "{\"block_type\": \"ability-table\", \"boundary_n\": 4}",
            ("{\"fold_key\": \"k\", \"episode_ordinal\": 4, \"fact_path\": \"%s\","
                    + " \"item_digest\": \"%s\", \"remove\": true}")
                .formatted(path, digest))
        .orElseThrow();
  }

  private JsonNode json(String raw) {
    return objectMapper.readTree(raw);
  }
}
