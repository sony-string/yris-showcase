package com.yris.admin.review.service;

import java.util.List;
import java.util.Set;

/**
 * 사실 목록이 지키는 고정값 — 쪽 크기, 위험 거름 어휘, 필수 블록, 참조 칸.
 *
 * <p>조회와 쓰기가 같은 값을 써야 하는 것만 여기 모은다. 화면이 «고칠 수 있다»고 그린 사실을 서버가 «고칠 수 없다»로 거절하는 어긋남은 대개 이런 고정값이 두 벌일
 * 때 생긴다.
 */
final class FactPolicy {

  /** 쪽 크기 기본값. */
  static final int DEFAULT_SIZE = 30;

  /** 쪽 크기 상한 — 쪽 상세가 본문을 실어 무겁다. */
  static final int MAX_SIZE = 50;

  /** 대상 고르기 최대 개수 — 화면이 한 번에 고를 수 있는 대상 수다. */
  static final int MAX_SUBJECTS = 50;

  /** 위험 거름 — 미래 누출·환각·채점 미완 셋 중 하나. 목록 정렬의 «위험 있음»과 같은 술어다. */
  static final String RISK_FLAGGED = "flagged";

  /** 위험 거름 어휘 — 묶음 술어 하나와 개별 신호 둘, 위험 상태 셋. */
  static final Set<String> RISK_FILTERS =
      Set.of(
          RISK_FLAGGED,
          "forward_bleed",
          "hallucination",
          "scoring_incomplete",
          "not_scored",
          "unknown");

  /** 위험 상태 — 채점 미완. 위험 있음 술어의 셋째 갈래다. */
  static final String RISK_STATE_SCORING_INCOMPLETE = "scoring_incomplete";

  /**
   * 늘 나와야 하는 블록 — 회차 요약·인물 관계도·최근 타임라인.
   *
   * <p>이 블록의 회차 사실을 다 지우면 그 회차 카드가 비어 가이드가 깨진다. 화면은 지우기 확인에서 남는 수가 0이면 경고한다(막지 않는다). 시즌 요약은 사실이 없어
   * 해당하지 않는다.
   */
  static final List<String> ALWAYS_PRESENT_BLOCKS =
      List.of("episode-summary", "character-graph", "timeline");

  /** 엔티티 키 블록 — 접기 키가 엔티티 식별자라 대표 키·이름표가 등재에서 온다. */
  static final Set<String> ENTITY_KEY_BLOCKS =
      Set.of("character-graph", "ability-table", "battle-record");

  /** 본문 안 엔티티 참조 칸 — 이름표를 붙여야 사람이 읽는다. */
  static final Set<String> ENTITY_REF_FIELDS =
      Set.of("entityId", "characterEntityId", "userEntityId");

  /** 하한 판정을 하는 값 종류 — 항목 배열. */
  static final String ITEM_ARRAY = "item_array";

  private FactPolicy() {}

  /** 그 접기 키로 회차·항목 단위 조작을 열 수 있는가 — 재개전 접미 키는 받지 않는다. */
  static boolean plainKey(String foldKey) {
    return !foldKey.contains(SourceCorrectionPolicy.REOPENED_KEY_SEPARATOR);
  }
}
