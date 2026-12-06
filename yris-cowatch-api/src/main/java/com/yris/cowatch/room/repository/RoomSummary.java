package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;
import java.util.UUID;

/**
 * 로비 요약 — 로비 목록이 방 하나를 그리는 데 쓰는 값. 로비 요약 hash에 JSON으로 들어간다.
 *
 * <p>작품 값(이은 작품·작품명·포스터 키·회차 번호)은 생성(복구면 복구) 때 작품 조회로 받은 것을 담는다 — 이은 작품 ID는 RDS에 없다. 포스터는 키로 저장하고,
 * 주소·방장 닉네임·시청자 수는 로비 응답이 조립 때 붙인다. 배너 키는 받은 그대로(없으면 null) 두고 목록용 키로 채우지 않는다 — 대신 쓰는 것은 주소를 붙일 때다.
 *
 * @param roomId 방
 * @param title 방제
 * @param visibility 방 종류
 * @param anime 작품
 * @param episodeRange 회차 범위
 * @param nowEpisode 지금 회차 — 생성 때는 시작 회차, 복구 때는 동기화 상태의 회차(없으면 시작 회차)
 * @param hostId 방장
 * @param createdAt 생성 시각
 * @param createdBySystem 봇이 연 방 — 생성 때는 방 행과 같은 값, 복구 때는 방 행 값. 이 칸이 없던 옛 요약과 null은 거짓으로 읽는다(원시
 *     {@code boolean}이면 옛 요약의 역직렬화가 실패한다). 로비 응답·방 조회에는 싣지 않는다
 * @param scheduledStartsAt 편성 방이면 지금 이어진 편성의 시작 시각, 아니면 null — 생성 때는 편성을 이은 값, 복구 때는 편성 표에서 다시 읽은
 *     값. 이 칸이 없던 옛 요약은 null로 읽는다. 로비 응답·방 응답에 그대로 싣는다
 * @param provider 방 OTT(SPEC-FDH-409-cowatch-api §3.7) — 생성 때는 방 행, 복구 때는 방 행 값. 이 칸이 없던 옛 요약과
 *     null은 {@code NETFLIX}로 읽는다. 로비 항목에 그대로 싣는다
 */
public record RoomSummary(
    String roomId,
    String title,
    RoomVisibility visibility,
    Anime anime,
    EpisodeRange episodeRange,
    EpisodeRef nowEpisode,
    UUID hostId,
    Instant createdAt,
    Boolean createdBySystem,
    Instant scheduledStartsAt,
    OttProvider provider) {

  public RoomSummary {
    if (createdBySystem == null) {
      createdBySystem = Boolean.FALSE;
    }
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** 편성 방이 아닌 방의 요약 — 편성 시작 시각을 비운다. OTT 칸을 모르는 옛 값({@code NETFLIX}). */
  public RoomSummary(
      String roomId,
      String title,
      RoomVisibility visibility,
      Anime anime,
      EpisodeRange episodeRange,
      EpisodeRef nowEpisode,
      UUID hostId,
      Instant createdAt,
      Boolean createdBySystem) {
    this(
        roomId,
        title,
        visibility,
        anime,
        episodeRange,
        nowEpisode,
        hostId,
        createdAt,
        createdBySystem,
        null);
  }

  /** OTT 칸을 모르는 옛 값 — {@code NETFLIX}. */
  public RoomSummary(
      String roomId,
      String title,
      RoomVisibility visibility,
      Anime anime,
      EpisodeRange episodeRange,
      EpisodeRef nowEpisode,
      UUID hostId,
      Instant createdAt,
      Boolean createdBySystem,
      Instant scheduledStartsAt) {
    this(
        roomId,
        title,
        visibility,
        anime,
        episodeRange,
        nowEpisode,
        hostId,
        createdAt,
        createdBySystem,
        scheduledStartsAt,
        OttProvider.NETFLIX);
  }

  /**
   * 요약의 작품.
   *
   * @param cowatchTitleId 같이보기 작품
   * @param animeId 이은 우리 작품. 없으면 null
   * @param title TMDB 작품명
   * @param coverAssetKey 목록용 포스터 S3 키. 없으면 null
   * @param bannerAssetKey 배너용 포스터 S3 키. 없으면 null
   */
  public record Anime(
      long cowatchTitleId,
      Long animeId,
      AnimeTitle title,
      String coverAssetKey,
      String bannerAssetKey) {}
}
