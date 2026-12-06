package com.yris.admin.activity.dto.api.external.response;

import com.yris.admin.common.dto.PageResponse;
import java.time.Instant;

/**
 * {@code GET /v1/anime/{animeId}/activities/transitions} 응답(ARCH-FDH-144 §5 ·
 * SPEC-FDH-144-transitions §3).
 *
 * <p>명령 기록과 같은 형태 — 공용 페이지 봉투 옆에 요약을 둔다. 봉투의 {@code totalCount}는 필터 결과 건수, 요약의 {@code totalCount}는
 * 작품 전체 건수다.
 */
public record TransitionActivityPageResponse(PageResponse<TransitionRow> page, Summary summary) {

  /**
   * 전이 한 줄 — {@code v_view_transition} 컬럼 12종을 camelCase로 그대로. 원인·상태·블록은 닫힌 열거로 검증하지 않는다(ARCH §5) —
   * 화면이 아는 값만 이름으로 바꾸고 나머지는 원값을 그린다.
   */
  public record TransitionRow(
      long transitionId,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      int version,
      String fromStatus,
      String toStatus,
      String actor,
      String cause,
      String reason,
      Instant occurredAt) {}

  public record Summary(long totalCount) {}
}
