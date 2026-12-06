package com.yris.admin.cowatchschedule.dto.api.external.response;

import java.time.Instant;
import java.util.UUID;

/**
 * 편성 한 칸 {@code Slot} — 편성표 조회의 한 줄이자 운영 편성 넣기 200 본문. 칸 이름·순서가 와이어 계약이다(어드민 웹과 맞춤). null 인 칸도 키를
 * 남긴다.
 *
 * @param opensAt {@code startsAt − 1시간} — 방을 여는 시각이자 취소 마감
 * @param scheduledBy 운영 편성이면 null
 * @param status {@code SCHEDULED}·{@code OPEN}·{@code LIVE}·{@code ENDED}
 * @param roomId {@code r_} + 32자 16진 — 이어진 방이 없으면 null
 * @param deletable 운영 편성이고 이어진 방이 없고 지금이 {@code opensAt} 전
 */
public record CowatchScheduleSlotResponse(
    UUID slotId,
    Instant startsAt,
    Instant endsAt,
    Instant opensAt,
    Anime anime,
    EpisodeRange episodeRange,
    ScheduledBy scheduledBy,
    String status,
    String roomId,
    boolean deletable,
    String provider) {

  /**
   * @param title 작품 한국어 이름 — 없으면 null
   * @param coverAssetUrl 목록용 포스터 — 없으면 null
   */
  public record Anime(long cowatchTitleId, String title, String coverAssetUrl) {}

  public record EpisodeRange(Episode start, Episode end) {}

  /**
   * @param season 모르면 null
   * @param episode 모르면 null
   */
  public record Episode(long cowatchEpisodeId, Integer season, Integer episode) {}

  /**
   * @param userId 회원 uid
   * @param nickname 못 읽었으면 null
   * @param nicknameCode 못 읽었으면 null
   */
  public record ScheduledBy(UUID userId, String nickname, String nicknameCode) {}
}
