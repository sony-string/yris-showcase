package com.yris.admin.policy.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 버전 응답 — 조회·만들기·저장·시행 공통(ARCH §5).
 *
 * @param status {@code DRAFT}·{@code ACTIVE}·{@code SUPERSEDED}
 * @param publishedAt 작성 중이면 null
 * @param bodyKo 비었으면 null
 * @param bodyEn 비었으면 null
 * @param history 이 버전이 된 작성본의 기록, 시간순
 */
public record PolicyVersionResponse(
    String slug,
    int version,
    String status,
    Instant publishedAt,
    String bodyKo,
    String bodyEn,
    List<HistoryItem> history) {

  /**
   * 기록 한 줄.
   *
   * @param action {@code CREATE}·{@code SAVE}·{@code PUBLISH}
   * @param at 기록 행의 {@code created_at}
   */
  public record HistoryItem(String action, String actorName, Instant at) {}
}
