package com.yris.admin.cowatchschedule.service;

import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * 같이보기 편성 한 칸 — {@code yris_cowatch.schedule_slot}에서 편성 실행이 읽는 칸만.
 *
 * @param endsAt 시작 + 범위 안 회차 러닝타임 합
 * @param provider 방 OTT — 봇 설정 {@code settings.provider}에 담는다(SPEC-FDH-409-admin §3.6)
 */
public record DispatchSlot(
    UUID id,
    Instant startsAt,
    Instant endsAt,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    Provider provider) {

  /** 넷플릭스 편성. */
  public DispatchSlot(
      UUID id,
      Instant startsAt,
      Instant endsAt,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId) {
    this(
        id,
        startsAt,
        endsAt,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        Provider.NETFLIX);
  }

  /** 봇을 띄울 때인가 — 문을 여는 시각({@code startsAt − openLead}) 이후이고 끝 시각 전. */
  public boolean open(Instant now, Duration openLead) {
    return !now.isBefore(startsAt.minus(openLead)) && now.isBefore(endsAt);
  }

  /** 끝 시각이 지났나. */
  public boolean ended(Instant now) {
    return !now.isBefore(endsAt);
  }
}
