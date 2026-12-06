package com.yris.cowatch.room.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.room.repository.RoomSummary;
import java.util.Optional;

/**
 * 작품 조회 결과에서 회차 번호를 찾고 작품 칸을 채운다 — 방은 작품·회차를 같이보기 ID로만 들고 있고, 번호·이름은 매번 작품 조회에서 붙인다.
 *
 * <p>작품이 지원 목록에서 빠졌으면(조회가 빈 값) 같이보기 ID만 남기고 번호·작품명·포스터·이은 작품을 null로 둔다.
 */
final class TitleEpisodes {

  /** 작품이 지원 목록에서 빠졌을 때의 작품명 — 늘 객체로 싣고 두 언어를 null로 둔다. */
  static final AnimeTitle UNKNOWN_TITLE = new AnimeTitle(null, null);

  private TitleEpisodes() {}

  /**
   * 회차 하나의 위치.
   *
   * @param season TMDB 시즌 번호
   * @param episode TMDB 시즌 안 화 번호
   */
  record Position(int season, int episode) implements Comparable<Position> {

    @Override
    public int compareTo(Position other) {
      int bySeason = Integer.compare(season, other.season);
      return bySeason != 0 ? bySeason : Integer.compare(episode, other.episode);
    }
  }

  /** 그 작품의 회차면 위치, 아니면 빈 값. */
  static Optional<Position> locate(SupportedTitle title, long cowatchEpisodeId) {
    for (Season season : title.seasons()) {
      for (Episode episode : season.episodes()) {
        if (episode.cowatchEpisodeId() == cowatchEpisodeId) {
          return Optional.of(new Position(season.number(), episode.number()));
        }
      }
    }
    return Optional.empty();
  }

  /** 회차 참조 — 작품에서 번호를 찾지 못하면 ID만 남긴다. */
  static EpisodeRef ref(Optional<SupportedTitle> title, long cowatchEpisodeId) {
    return title
        .flatMap(t -> locate(t, cowatchEpisodeId))
        .map(p -> new EpisodeRef(cowatchEpisodeId, p.season(), p.episode()))
        .orElseGet(() -> new EpisodeRef(cowatchEpisodeId, null, null));
  }

  static EpisodeRange range(Optional<SupportedTitle> title, long start, long end) {
    return new EpisodeRange(ref(title, start), ref(title, end));
  }

  /** 스냅샷의 작품 — 포스터는 CDN 절대 주소로 바꿔 싣는다. */
  static RoomAnime snapshotAnime(
      long cowatchTitleId, Optional<SupportedTitle> title, AssetUrlFactory assets) {
    return title
        .map(
            t ->
                new RoomAnime(
                    cowatchTitleId,
                    t.animeId(),
                    t.title() == null ? UNKNOWN_TITLE : t.title(),
                    assets.absoluteUrl(t.coverAssetKey()),
                    bannerAssetUrl(assets, t.bannerAssetKey(), t.coverAssetKey())))
        .orElseGet(() -> new RoomAnime(cowatchTitleId, null, UNKNOWN_TITLE, null, null));
  }

  /**
   * 배너 자리의 주소 — 배너 포스터가 없으면 목록용 포스터 주소로 대신하고, 둘 다 없으면 null이다.
   *
   * <p>대신 쓰는 규칙은 서버의 이 한 곳(스냅샷과 로비 응답이 함께 부른다)에만 둔다 — 화면(웹·확장)은 받은 값만 그리므로 소비자마다 같은 규칙을 되풀이하지 않는다.
   * 로비 요약에는 대신 쓴 값이 아니라 받은 키를 그대로 저장한다. 대신 쓴 키를 저장하면 배너가 없다는 사실이 지워져, 규칙이 바뀌어도 이미 저장된 요약은 따라오지 못한다.
   */
  static String bannerAssetUrl(
      AssetUrlFactory assets, String bannerAssetKey, String coverAssetKey) {
    return assets.absoluteUrl(bannerAssetKey != null ? bannerAssetKey : coverAssetKey);
  }

  /** 로비 요약의 작품 — 포스터는 키 그대로 둔다(주소는 로비 응답이 붙인다). 배너가 없어도 목록용 키로 채우지 않는다. */
  static RoomSummary.Anime summaryAnime(long cowatchTitleId, Optional<SupportedTitle> title) {
    return title
        .map(
            t ->
                new RoomSummary.Anime(
                    cowatchTitleId,
                    t.animeId(),
                    t.title() == null ? UNKNOWN_TITLE : t.title(),
                    t.coverAssetKey(),
                    t.bannerAssetKey()))
        .orElseGet(() -> new RoomSummary.Anime(cowatchTitleId, null, UNKNOWN_TITLE, null, null));
  }
}
