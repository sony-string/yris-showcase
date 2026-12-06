package com.yris.cowatch.schedule.repository;

import com.yris.cowatch.common.catalog.OttProvider;
import java.time.Instant;
import java.util.UUID;

/**
 * 편성 한 행.
 *
 * @param id 편성 ID(UUID v7) — API {@code slotId}
 * @param weekStart 시작 시각이 속한 주의 월 00:00 KST
 * @param startsAt 시작 시각
 * @param endsAt 끝 시각 — 시작 + 범위 안 회차 러닝타임 합
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param scheduledBy 편성한 회원. 운영 편성이면 null
 * @param roomUid 마지막으로 이어진 방. 없으면 null
 * @param discordEventId 맞춰 둔 디스코드 서버 이벤트 ID. 없으면 null
 * @param provider 편성 OTT(V28) — 칸을 모르는 옛 admin-api가 넣은 행은 {@code NETFLIX}
 */
public record ScheduleSlotRow(
    UUID id,
    Instant weekStart,
    Instant startsAt,
    Instant endsAt,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    UUID scheduledBy,
    UUID roomUid,
    String discordEventId,
    OttProvider provider) {

  public ScheduleSlotRow {
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** OTT 칸을 모르는 옛 값 — {@code NETFLIX} 편성. */
  public ScheduleSlotRow(
      UUID id,
      Instant weekStart,
      Instant startsAt,
      Instant endsAt,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      UUID scheduledBy,
      UUID roomUid,
      String discordEventId) {
    this(
        id,
        weekStart,
        startsAt,
        endsAt,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        scheduledBy,
        roomUid,
        discordEventId,
        OttProvider.NETFLIX);
  }
}
