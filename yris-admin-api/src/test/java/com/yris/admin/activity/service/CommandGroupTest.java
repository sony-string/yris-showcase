package com.yris.admin.activity.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 명령 갈래가 계약 어휘를 <strong>전수 커버</strong>하는가(ARCH-FDH-144 §4 불변식 ③ · SPEC 케이스 6).
 *
 * <p>갈래 배정을 빠뜨린 유형은 갈래 필터에서 조용히 누락된다 — 「전체」에서만 보이고 아무도 알아채지 못한다. 그래서 합집합을 계약 문면(21종)과 대조한다. 계약에 유형이
 * 늘면 아래 목록을 갱신하는 순간 이 테스트가 먼저 깨져 배정을 강제한다. 실제 스키마의 제약과 대조하는 짝은 통합 테스트({@code ActivityCommandsIT})에
 * 있다.
 */
class CommandGroupTest {

  /**
   * 계약 명령 유형 21종 — {@code admin-contract-reference.md} §3.3 {@code command_type} 문면 13종에 등장인물 결정
   * 8종(파이프라인 마이그레이션 0215 · 0217)을 더했다.
   */
  private static final List<String> CONTRACT_COMMAND_TYPES =
      List.of(
          "block_regen",
          "delta_correct",
          "soft_hide",
          "soft_hide_release",
          "retranslate",
          "glossary_correct",
          "enrich_promote",
          "enrich_reject",
          "mapping_correct",
          "song_link_confirm",
          "song_link_reject",
          "source_mapping_correct",
          "subtitle_absence_confirm",
          "entity_merge",
          "entity_unmerge",
          "cast_designate",
          "cast_designate_clear",
          "entity_split",
          "entity_split_clear",
          "portrait_reveal",
          "portrait_reveal_clear");

  @Test
  @DisplayName("8갈래의 합집합이 계약 21종과 같고 겹침이 없다")
  void groupsCoverEveryContractTypeExactlyOnce() {
    List<String> assigned =
        Arrays.stream(CommandGroup.values())
            .flatMap(group -> group.commandTypes().stream())
            .toList();

    assertThat(assigned)
        .as("겹치는 유형이 있으면 한 명령이 두 칩에 든다")
        .doesNotHaveDuplicates()
        .as("빠진 유형은 갈래 필터에서 조용히 사라진다")
        .containsExactlyInAnyOrderElementsOf(CONTRACT_COMMAND_TYPES);
  }

  /** 케이스 16(SPEC-FDH-355-identity-api) — 등장인물 갈래는 결정 8종(나누기 둘 포함 — SPEC-FDH-355-split)만 연다. */
  @Test
  @DisplayName("등장인물 갈래는 결정 8종만 연다")
  void characterGroupOpensEightDecisionTypes() {
    assertThat(CommandGroup.fromSlug("character"))
        .map(CommandGroup::commandTypes)
        .hasValue(
            List.of(
                "entity_merge",
                "entity_unmerge",
                "cast_designate",
                "cast_designate_clear",
                "entity_split",
                "entity_split_clear",
                "portrait_reveal",
                "portrait_reveal_clear"));
  }

  @Test
  @DisplayName("슬러그는 갈래마다 유일하고 되찾을 수 있다")
  void slugsRoundTrip() {
    List<String> slugs = Arrays.stream(CommandGroup.values()).map(CommandGroup::slug).toList();
    assertThat(slugs).doesNotHaveDuplicates();
    for (CommandGroup group : CommandGroup.values()) {
      assertThat(CommandGroup.fromSlug(group.slug())).contains(group);
    }
  }

  @Test
  @DisplayName("모르는 슬러그는 비어 있다 — 거절의 종류는 검증기가 정한다")
  void unknownSlugIsEmpty() {
    assertThat(CommandGroup.fromSlug("foo")).isEmpty();
    assertThat(CommandGroup.fromSlug("GLOSSARY")).as("대소문자를 접지 않는다").isEmpty();
  }
}
