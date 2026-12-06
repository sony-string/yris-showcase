package com.yris.core.progress.dto.api.external.response;

import java.util.List;

/**
 * {@code POST /v1/users/me/reading-history/sync} 200 응답 (ARCH §5 · SD-12).
 *
 * <p>{@code items}는 병합 <b>후</b> 상태이며 통합 조회와 같은 모양이다 — FE가 병합 결과를 다시 조회하지 않아도 된다.
 *
 * <p>{@code skipped}가 비어 있지 않으면 FE는 완료 안내에 제외 사실을 덧붙인다(문구는 FDH-106). 이 배열이 없으면 병합 후 로컬이
 * 삭제되면서(FR-12) 사용자 데이터가 소리 없이 사라진다 — "유실 0건"(SC-2)이 검증 불가능해지는 지점이다.
 */
public record ReadingHistorySyncResponse(
    List<ReadingHistoryResponse.Item> items, List<SkippedItem> skipped) {

  /**
   * 실존하지 않아 제외된 항목.
   *
   * <p>{@code reason}은 오류 카탈로그와 같은 슬러그({@code anime-not-found}·{@code episode-not-found})다 — 같은 원인을
   * 선언 경로는 오류로, 병합 경로는 제외로 다룰 뿐이라 FE가 어휘를 두 벌 익힐 이유가 없다.
   */
  public record SkippedItem(String axis, long animeId, int season, int episode, String reason) {}
}
