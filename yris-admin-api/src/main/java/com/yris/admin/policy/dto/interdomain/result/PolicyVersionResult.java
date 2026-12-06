package com.yris.admin.policy.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 버전 하나 — 조회·만들기·저장·시행이 같은 모양을 낸다(ARCH §5).
 *
 * @param status {@code DRAFT}·{@code ACTIVE}·{@code SUPERSEDED}
 * @param publishedAt 시행 시각 — 작성 중이면 null
 * @param bodyKo 한국어 본문 — 비었으면 null
 * @param bodyEn 영어 본문 — 비었으면 null
 * @param history 이 버전이 된 작성본의 기록, 시간순
 */
public record PolicyVersionResult(
    String slug,
    int version,
    String status,
    Instant publishedAt,
    String bodyKo,
    String bodyEn,
    List<HistoryItem> history) {

  public PolicyVersionResult {
    history = List.copyOf(history);
  }

  /**
   * 기록 한 줄.
   *
   * @param action {@code CREATE}·{@code SAVE}·{@code PUBLISH}
   * @param actorName 그 조작의 어드민
   * @param at 기록 시각
   */
  public record HistoryItem(String action, String actorName, Instant at) {}
}
