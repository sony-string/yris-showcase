package com.yris.cowatch.room.dto.api.external.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 방 생성 요청.
 *
 * <p>방제 길이·문자 규칙(코드 포인트 수·제어 문자)은 서비스가 본다 — {@code @Size}는 이모지 하나를 두 글자로 센다.
 *
 * @param title 방제
 * @param visibility {@code PUBLIC}·{@code PRIVATE}
 * @param cowatchTitleId 같이보기 작품
 * @param episodeRange 회차 범위
 * @param joinCode 입장 코드 — 공개방은 없거나 null이어야 한다
 * @param scheduleSlotId 편성 ID(편성표 {@code slotId}) — 시스템 계정만 싣는다. 없거나 null이면 편성과 잇지 않는다
 * @param provider 방 OTT(SPEC-FDH-409-cowatch-api §3.4) — {@code NETFLIX}·{@code TVING}·{@code
 *     COUPANG_PLAY} 글자만(대소문자 그대로). 없거나 null이면 {@code NETFLIX}. 그 밖 글자·빈 글자는 검증이, 글자 아닌 값은 파싱이 400
 *     {@code invalid-request}로 막는다
 */
public record CreateRoomRequest(
    @NotNull String title,
    @NotNull @Pattern(regexp = "PUBLIC|PRIVATE") String visibility,
    @NotNull @Min(1) Long cowatchTitleId,
    @NotNull @Valid EpisodeRange episodeRange,
    String joinCode,
    String scheduleSlotId,
    @Pattern(regexp = "NETFLIX|TVING|COUPANG_PLAY") String provider) {

  /** OTT 칸 없이 — {@code NETFLIX} 방. */
  public CreateRoomRequest(
      String title,
      String visibility,
      Long cowatchTitleId,
      EpisodeRange episodeRange,
      String joinCode,
      String scheduleSlotId) {
    this(title, visibility, cowatchTitleId, episodeRange, joinCode, scheduleSlotId, null);
  }

  /** 편성 ID 없이 — 편성과 잇지 않는 생성. */
  public CreateRoomRequest(
      String title,
      String visibility,
      Long cowatchTitleId,
      EpisodeRange episodeRange,
      String joinCode) {
    this(title, visibility, cowatchTitleId, episodeRange, joinCode, null, null);
  }

  /** 입장 코드를 가린다 — 요청이 로그·예외 메시지에 실려도 코드가 나가지 않게. */
  @Override
  public String toString() {
    return ("CreateRoomRequest[title=%s, visibility=%s, cowatchTitleId=%s, episodeRange=%s,"
            + " joinCode=%s, scheduleSlotId=%s, provider=%s]")
        .formatted(
            title,
            visibility,
            cowatchTitleId,
            episodeRange,
            joinCode == null ? null : "***",
            scheduleSlotId,
            provider);
  }

  /**
   * 회차 범위.
   *
   * @param startCowatchEpisodeId 시작 회차
   * @param endCowatchEpisodeId 끝 회차
   */
  public record EpisodeRange(
      @NotNull @Min(1) Long startCowatchEpisodeId, @NotNull @Min(1) Long endCowatchEpisodeId) {}
}
