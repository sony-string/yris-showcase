package com.yris.cowatch.schedule.dto.interdomain.command;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.usage.UsageContext;
import java.time.Instant;
import java.util.UUID;

/**
 * 편성 하나를 넣는다.
 *
 * @param userId 편성하는 회원
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param startsAt 시작 시각
 * @param usage 요청의 기록 문맥 — 시스템 계정 토큰인지를 여기서 본다
 * @param provider 편성 OTT. null이면 {@code NETFLIX}
 */
public record CreateScheduleSlotCommand(
    UUID userId,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    Instant startsAt,
    UsageContext usage,
    OttProvider provider) {

  public CreateScheduleSlotCommand {
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** OTT 칸 없이 — {@code NETFLIX} 편성. */
  public CreateScheduleSlotCommand(
      UUID userId,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      Instant startsAt,
      UsageContext usage) {
    this(
        userId,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        startsAt,
        usage,
        OttProvider.NETFLIX);
  }
}
