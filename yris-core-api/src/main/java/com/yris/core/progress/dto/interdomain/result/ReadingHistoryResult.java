package com.yris.core.progress.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 두 축 통합 조회 결과 — 이어보기 입력 (FR-15 · §6 D-8).
 *
 * <p>{@code items}는 <b>이미 정렬된</b> 상태다: ① 최근 조회가 있는 작품이 앞(최근 조회 시각 내림차순) ② 최근 조회 없이 선언만 한 작품이 뒤(선언
 * 시각 내림차순) — 2그룹(SD-13). 소비 화면(FDH-26)이 받은 순서 그대로 그린다(뷰 주도 — PRD §7).
 */
public record ReadingHistoryResult(List<Item> items) {

  /**
   * 작품 하나의 두 축 상태.
   *
   * <p>{@code landing}은 서버가 조립한다 — 최근 조회, 없으면 진행도 폴백(SD-1). 두 축 중 하나 이상이 있어야 항목이 되므로 {@code
   * landing}은 언제나 값이 있고, {@code progress}·{@code recentView}는 각각 null일 수 있다.
   */
  public record Item(
      long animeId,
      String titleKo,
      String titleEn,
      EpisodePoint landing,
      AxisPoint progress,
      AxisPoint recentView) {}

  /** 회차 위치 — (시즌, 시즌 내 회차) 튜플(decisions.md D-35). */
  public record EpisodePoint(int season, int episode) {}

  /** 한 축의 값과 그 축의 갱신 시각. */
  public record AxisPoint(int season, int episode, Instant updatedAt) {}
}
