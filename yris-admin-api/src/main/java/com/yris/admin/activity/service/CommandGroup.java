package com.yris.admin.activity.service;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 활동 기록의 명령 갈래 — 화면 칩 8개와 그것이 여는 계약 명령 유형의 집합(ARCH-FDH-144 §6 LD-3 · SPEC §3 배정 표).
 *
 * <p>갈래 정의를 <strong>서버가 소유</strong>한다. 요청은 슬러그를 나르고 서버가 그것을 {@code command_type IN (...)}으로 전개한다 —
 * 정의가 한 곳에 모여 화면과 서버가 어긋날 수 없다.
 *
 * <p>대가: 계약에 유형이 추가될 때 여기 배정을 빠뜨리면 그 명령이 갈래 필터에서 조용히 누락된다(「전체」에서만 보인다). 완화 — 8갈래의 합집합이 계약 어휘 21종과
 * 같음을 테스트가 확인한다(ARCH §4 불변식 ③). 계약에 유형이 늘면 그 테스트가 먼저 깨져 배정을 강제한다.
 */
public enum CommandGroup {
  BLOCK_FEEDBACK("block-feedback", "block_regen", "delta_correct", "retranslate"),
  EXPOSURE("exposure", "soft_hide", "soft_hide_release"),
  GLOSSARY("glossary", "glossary_correct"),
  SUBTITLE("subtitle", "subtitle_absence_confirm"),
  SONG_LINK("song-link", "song_link_confirm", "song_link_reject"),
  SOURCE_MAPPING("source-mapping", "mapping_correct", "source_mapping_correct"),
  ENRICHMENT("enrichment", "enrich_promote", "enrich_reject"),
  CHARACTER(
      "character",
      "entity_merge",
      "entity_unmerge",
      "cast_designate",
      "cast_designate_clear",
      "entity_split",
      "entity_split_clear",
      "portrait_reveal",
      "portrait_reveal_clear");

  private final String slug;
  private final List<String> commandTypes;

  CommandGroup(String slug, String... commandTypes) {
    this.slug = slug;
    this.commandTypes = List.of(commandTypes);
  }

  /** 요청 파라미터가 나르는 값. */
  public String slug() {
    return slug;
  }

  /** 이 갈래가 여는 계약 명령 유형 — 조회가 {@code IN} 조건으로 전개한다. */
  public List<String> commandTypes() {
    return commandTypes;
  }

  /** 슬러그로 갈래를 찾는다. 모르는 값은 비어 있다 — 거절의 종류는 부르는 쪽이 정한다. */
  public static Optional<CommandGroup> fromSlug(String slug) {
    return Arrays.stream(values()).filter(group -> group.slug.equals(slug)).findFirst();
  }
}
