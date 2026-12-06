package com.yris.core.progress.dto.interdomain.result;

import com.yris.core.progress.ReadingHistoryAxis;
import com.yris.core.progress.SkipReason;
import java.util.List;

/**
 * 동기화 병합 결과 (FR-11 · SD-12).
 *
 * <p>{@code history}는 병합 <b>후</b>의 전체 상태로, 통합 조회와 같은 모양이다 — FE가 병합 결과를 다시 조회하지 않아도 되게 한다(§5).
 *
 * <p>{@code skipped}가 비어 있지 않으면 FE가 완료 안내에 제외 사실을 덧붙인다. 이 목록이 없으면 병합 후 로컬이 삭제되면서(FR-12) 사용자 데이터가 소리
 * 없이 사라지고, "유실 0건"(SC-2)을 검증할 방법 자체가 없어진다(SD-12).
 */
public record ReadingHistorySyncResult(ReadingHistoryResult history, List<SkippedEntry> skipped) {

  /** 실존하지 않아 제외된 항목 — 어느 축의 어떤 회차가 왜 빠졌는지. */
  public record SkippedEntry(
      ReadingHistoryAxis axis, long animeId, int season, int episode, SkipReason reason) {}
}
