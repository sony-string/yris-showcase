package com.yris.core.progress.dto.interdomain.command;

import java.time.Instant;
import java.util.List;

/**
 * 로컬 스냅샷 업로드 입력 — 동기화 병합 (FR-11 · §6 D-4).
 *
 * <p>와이어에서는 작품별 맵({@code {"12": {...}}})이지만 여기서는 <b>축별 목록</b>이다 — 병합은 항목 단위 연산이고, 맵으로 들고 다니면 제외된
 * 항목({@code skipped})을 만들 때마다 키를 되짚어야 한다. 맵→목록 변환은 웹 경계(컨트롤러)가 한다.
 *
 * <p>{@code updatedAt}은 <b>클라이언트 시각</b>이다(로컬 스토리지 계약 — §6 D-6). 비교에는 이 원값을 쓰되 저장 시각은 서버 시각으로 캡한다(§6
 * D-4) — 시계가 틀어진 기기의 항목이 이후 갱신을 영구히 이기는 오염을 막는다.
 */
public record SyncReadingHistoryCommand(
    Long userId, List<AxisEntry> progress, List<AxisEntry> recentView) {

  /** 한 축의 한 작품 항목. */
  public record AxisEntry(long animeId, int season, int episode, Instant updatedAt) {}
}
