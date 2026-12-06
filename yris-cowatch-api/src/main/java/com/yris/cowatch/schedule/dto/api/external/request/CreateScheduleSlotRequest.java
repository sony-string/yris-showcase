package com.yris.cowatch.schedule.dto.api.external.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;

/**
 * 편성 넣기 요청 — 작품·회차 범위는 방 만들기 몸통과 같은 꼴이다.
 *
 * <p>시작 시각 규칙(30분 단위·이번 주·편성 마감보다 넘게 남음)은 서비스가 본다. 여기서는 칸 있음·타입만 본다.
 *
 * @param cowatchTitleId 같이보기 작품
 * @param episodeRange 회차 범위
 * @param startsAt 시작 시각 — ISO-8601, {@code Z}도 {@code +09:00} 같은 오프셋도 받는다
 * @param provider 편성 OTT — 방 만들기 요청과 같은 규칙(SPEC-FDH-409-cowatch-api §3.5). 없거나 null이면 {@code
 *     NETFLIX}
 */
public record CreateScheduleSlotRequest(
    @NotNull @Min(1) Long cowatchTitleId,
    @NotNull @Valid EpisodeRange episodeRange,
    @NotNull Instant startsAt,
    @Pattern(regexp = "NETFLIX|TVING|COUPANG_PLAY") String provider) {

  /**
   * 회차 범위.
   *
   * @param startCowatchEpisodeId 시작 회차
   * @param endCowatchEpisodeId 끝 회차
   */
  public record EpisodeRange(
      @NotNull @Min(1) Long startCowatchEpisodeId, @NotNull @Min(1) Long endCowatchEpisodeId) {}
}
