package com.yris.admin.cowatchschedule.dto.interdomain.result;

import java.time.Instant;
import java.util.UUID;

/**
 * 편성 한 칸 — 편성표 조회의 한 줄이자 운영 편성 넣기 200 본문.
 *
 * @param opensAt 방을 여는 시각 = {@code startsAt − open-lead}(1시간). 운영 편성 취소 마감이기도 하다
 * @param scheduledBy 편성한 회원 — 운영 편성이면 null
 * @param status 시각만으로 계산한 상태
 * @param roomId 마지막으로 이어진 방({@code r_} + 하이픈 뺀 32자) — 없으면 null
 * @param deletable 어드민이 취소할 수 있나 — 운영 편성이고 이어진 방이 없고 {@code now < opensAt}
 * @param provider 방 OTT {@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}(SPEC-FDH-409-admin §3.6)
 */
public record CowatchScheduleSlotResult(
    UUID slotId,
    Instant startsAt,
    Instant endsAt,
    Instant opensAt,
    Anime anime,
    EpisodeRange episodeRange,
    ScheduledBy scheduledBy,
    Status status,
    String roomId,
    boolean deletable,
    String provider) {

  /**
   * 작품.
   *
   * @param title 한국어 이름(편성 방 제목이 쓰는 값) — 작품이 없거나 지웠거나 이름이 비면 null
   * @param coverAssetUrl 목록용 포스터 완성 URL — 없으면 null
   */
  public record Anime(long cowatchTitleId, String title, String coverAssetUrl) {}

  /** 회차 범위(시작·끝 포함). */
  public record EpisodeRange(Episode start, Episode end) {}

  /**
   * 회차 하나.
   *
   * @param season 시즌 번호 — 그 작품의 지우지 않은 회차가 아니면 null
   * @param episode 화 번호 — 같음
   */
  public record Episode(long cowatchEpisodeId, Integer season, Integer episode) {}

  /**
   * 편성한 회원.
   *
   * @param userId 회원 uid(AT {@code sub}) — 늘 값이 있다
   * @param nickname 닉네임 — 못 읽었거나 탈퇴했으면 null
   * @param nicknameCode 6자리 0 채움 코드 — 같음
   */
  public record ScheduledBy(UUID userId, String nickname, String nicknameCode) {}

  /** 시각만으로 계산한 상태 — 위에서부터 {@code now < opensAt}·{@code < startsAt}·{@code < endsAt}·그 밖. */
  public enum Status {
    SCHEDULED,
    OPEN,
    LIVE,
    ENDED
  }
}
