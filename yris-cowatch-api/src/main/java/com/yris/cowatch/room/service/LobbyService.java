package com.yris.cowatch.room.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.dto.interdomain.query.LobbyPageQuery;
import com.yris.cowatch.room.dto.interdomain.result.LobbyAnimeResult;
import com.yris.cowatch.room.dto.interdomain.result.LobbyPageResult;
import com.yris.cowatch.room.dto.interdomain.result.LobbyRoomResult;
import com.yris.cowatch.room.repository.AnimeRoomCount;
import com.yris.cowatch.room.repository.LobbyEntry;
import com.yris.cowatch.room.repository.LobbyPageRead;
import com.yris.cowatch.room.repository.LobbySelection;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomSummary;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비회원 로비 목록 — 고른 필터·정렬 집합에서 커서 다음 한 페이지를 꺼내 방장 닉네임과 작품 후보를 붙인다.
 *
 * <p>Redis만 읽는다(RDS로 대신 읽지 않는다). 검색이 없으면 집합에서 커서 다음 몇 개만, 검색이 있으면 집합 전체(열린 방 수백 개)를 읽어 방제·두 언어
 * 작품명으로 거른다. 요약이 빠진 고아 멤버는 꺼낸 수에는 들지만 목록에는 싣지 않는다 — 대조 작업이 곧 치운다.
 *
 * <p>검색어·필터 값은 로그·지표 어디에도 남기지 않는다(검색 기록을 남기지 않는 것이 제품 결정이다). 형식 오류도 값 없이 400만 낸다.
 */
@Slf4j
@Service
public class LobbyService {

  private final RoomRedisRepository redis;
  private final DisplayNameResolver displayNames;
  private final AssetUrlFactory assets;
  private final JsonMapper jsonMapper;
  private final int pageSize;

  public LobbyService(
      RoomRedisRepository redis,
      DisplayNameResolver displayNames,
      AssetUrlFactory assets,
      JsonMapper jsonMapper,
      LobbyProperties properties) {
    this.redis = redis;
    this.displayNames = displayNames;
    this.assets = assets;
    this.jsonMapper = jsonMapper;
    this.pageSize = properties.pageSize();
  }

  /**
   * 로비 한 페이지.
   *
   * @throws InvalidRequestException 정렬 값이 틀리거나, 검색어가 너무 길거나, 커서를 풀 수 없거나 조건이 바뀐 커서일 때
   */
  public LobbyPageResult page(LobbyPageQuery query) {
    LobbySort sort =
        blank(query.sort())
            ? LobbySort.DEFAULT
            : LobbySort.of(query.sort()).orElseThrow(InvalidRequestException::new);
    String normalized = blank(query.title()) ? "" : LobbySearchText.normalize(query.title());
    if (!normalized.isEmpty()
        && LobbySearchText.length(query.title()) > LobbySearchText.MAX_LENGTH) {
      throw new InvalidRequestException();
    }
    RoomVisibility visibility = query.visibility();
    Long cowatchTitleId = query.cowatchTitleId();
    String digest = LobbyCursor.digest(sort, visibility, cowatchTitleId, normalized);
    Long after =
        blank(query.cursor()) ? null : LobbyCursor.decode(jsonMapper, query.cursor(), digest);
    LobbySelection selection =
        new LobbySelection(cowatchTitleId, visibility, sort.byViewers(), sort.descending());

    Slice slice =
        normalized.isEmpty()
            ? plainSlice(selection, after)
            : searchSlice(selection, after, sort.descending(), normalized);
    String nextCursor =
        slice.nextScore() == null
            ? null
            : LobbyCursor.encode(jsonMapper, slice.nextScore(), digest);
    return new LobbyPageResult(rooms(slice.entries()), animes(), nextCursor, slice.total());
  }

  /** 검색 없음 — 커서 다음 한 페이지 + 1개를 꺼낸다. 한 개 더 있으면 이 페이지 마지막으로 훑은 멤버의 점수가 다음 커서다. */
  private Slice plainSlice(LobbySelection selection, Long after) {
    LobbyPageRead read = redis.lobbyPage(selection, after, pageSize + 1);
    List<LobbyEntry> scanned = read.entries();
    List<LobbyEntry> page = scanned.subList(0, Math.min(pageSize, scanned.size()));
    Long next = scanned.size() > pageSize ? page.getLast().score() : null;
    return new Slice(page.stream().filter(e -> e.summary() != null).toList(), next, read.total());
  }

  /** 검색 — 집합 전체에서 일치하는 방만 남긴 뒤 커서 다음 한 페이지. 총수는 커서와 무관한 전체 일치 수다. */
  private Slice searchSlice(
      LobbySelection selection, Long after, boolean descending, String normalized) {
    List<LobbyEntry> matches =
        redis.lobbyScan(selection).stream()
            .filter(e -> e.summary() != null && matches(e.summary(), normalized))
            .toList();
    List<LobbyEntry> rest =
        after == null
            ? matches
            : matches.stream()
                .filter(e -> descending ? e.score() < after : e.score() > after)
                .toList();
    List<LobbyEntry> page = rest.subList(0, Math.min(pageSize, rest.size()));
    Long next = rest.size() > pageSize ? page.getLast().score() : null;
    return new Slice(page, next, matches.size());
  }

  /** 방제나 두 언어 작품명 중 하나라도 검색어를 담으면 일치다. 비어 있는 언어는 비교하지 않는다. */
  private static boolean matches(RoomSummary summary, String normalized) {
    if (LobbySearchText.contains(summary.title(), normalized)) {
      return true;
    }
    AnimeTitle title = summary.anime().title();
    return title != null
        && (LobbySearchText.contains(title.ko(), normalized)
            || LobbySearchText.contains(title.en(), normalized));
  }

  /** 이 페이지 방장만 한 번에 푼다. 풀지 못한 방장은 닉네임·코드를 null로 둔다. */
  private List<LobbyRoomResult> rooms(List<LobbyEntry> entries) {
    Set<UUID> hosts = new LinkedHashSet<>();
    entries.stream().map(LobbyEntry::summary).forEach(summary -> hosts.add(summary.hostId()));
    Map<UUID, DisplayName> names = resolve(hosts);
    return entries.stream().map(e -> room(e, names.get(e.summary().hostId()))).toList();
  }

  private Map<UUID, DisplayName> resolve(Set<UUID> hosts) {
    try {
      return displayNames.resolve(hosts);
    } catch (RuntimeException e) {
      log.warn("lobby host nicknames unavailable — responding without them cause={}", e.toString());
      return Map.of();
    }
  }

  private LobbyRoomResult room(LobbyEntry entry, DisplayName name) {
    RoomSummary summary = entry.summary();
    RoomSummary.Anime anime = summary.anime();
    return new LobbyRoomResult(
        summary.roomId(),
        summary.title(),
        RoomStatus.LIVE,
        summary.visibility(),
        new RoomAnime(
            anime.cowatchTitleId(),
            anime.animeId(),
            anime.title() == null ? new AnimeTitle(null, null) : anime.title(),
            assets.absoluteUrl(anime.coverAssetKey()),
            TitleEpisodes.bannerAssetUrl(assets, anime.bannerAssetKey(), anime.coverAssetKey())),
        summary.episodeRange(),
        summary.nowEpisode(),
        host(summary, name),
        entry.viewerCount(),
        summary.createdAt(),
        null,
        summary.scheduledStartsAt(),
        summary.provider());
  }

  /** 방장 — 해소기가 푼 값(못 풀면 null). */
  private static RoomHost host(RoomSummary summary, DisplayName name) {
    return new RoomHost(
        summary.hostId(),
        name == null ? null : name.nickname(),
        name == null ? null : name.nicknameCode());
  }

  /** 작품 후보 — 방이 없거나 작품명이 없는 작품은 빼고, 방 수 많은 순·같으면 작품 ID 순. */
  private List<LobbyAnimeResult> animes() {
    return redis.animeRoomCounts().stream()
        .filter(a -> a.roomCount() > 0 && named(a.title()))
        .sorted(
            Comparator.comparingLong(AnimeRoomCount::roomCount)
                .reversed()
                .thenComparingLong(AnimeRoomCount::cowatchTitleId))
        .map(a -> new LobbyAnimeResult(a.cowatchTitleId(), a.animeId(), a.title(), a.roomCount()))
        .toList();
  }

  private static boolean named(AnimeTitle title) {
    return title != null && (title.ko() != null || title.en() != null);
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  /**
   * 한 페이지로 고른 방과 다음 커서 점수.
   *
   * @param entries 싣는 방(요약 있음)
   * @param nextScore 다음 커서 점수. 끝이면 null
   * @param total 필터·검색을 적용한 방 수
   */
  private record Slice(List<LobbyEntry> entries, Long nextScore, long total) {
    Slice {
      Objects.requireNonNull(entries);
    }
  }
}
