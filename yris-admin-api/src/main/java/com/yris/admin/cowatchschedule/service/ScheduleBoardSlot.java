package com.yris.admin.cowatchschedule.service;

import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Instant;
import java.util.UUID;

/**
 * 편성표 한 칸 — {@code yris_cowatch.schedule_slot}에서 조회·넣기·취소가 쓰는 칸만(취소된 편성은 여기 오지 않는다).
 *
 * @param scheduledBy 편성한 회원 uid — 운영 편성이면 null
 * @param roomUid 마지막으로 이어진 방 — 없으면 null
 * @param provider 방 OTT(SPEC-FDH-409-admin §3.6)
 */
public record ScheduleBoardSlot(
    UUID id,
    Instant startsAt,
    Instant endsAt,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    UUID scheduledBy,
    UUID roomUid,
    Provider provider) {

  /** 넷플릭스 편성. */
  public ScheduleBoardSlot(
      UUID id,
      Instant startsAt,
      Instant endsAt,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      UUID scheduledBy,
      UUID roomUid) {
    this(
        id,
        startsAt,
        endsAt,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        scheduledBy,
        roomUid,
        Provider.NETFLIX);
  }
}
