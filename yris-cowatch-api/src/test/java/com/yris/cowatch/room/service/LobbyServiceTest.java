package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 로비 목록 서비스 — 집합 선택·페이지 자르기·검색·작품 후보·닉네임 실패. Redis와 해소기는 대역이다. */
class LobbyServiceTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");

  private RoomRedisRepository redis;
  private DisplayNameResolver names;
  private LobbyService service;

  @BeforeEach
  void setUp() {
    redis = mock(RoomRedisRepository.class);
    names = mock(DisplayNameResolver.class);
    when(names.resolve(anySet())).thenReturn(Map.of());
    when(redis.animeRoomCounts()).thenReturn(List.of());
    service =
        new LobbyService(
            redis,
            names,
            new AssetUrlFactory(new AssetProperties("https://asset.test/")),
            JSON,
            new LobbyProperties(
                24,
                Duration.ofSeconds(30),
                false,
                Duration.ofSeconds(30),
                Duration.ofSeconds(5),
                Duration.ofSeconds(60),
                Duration.ofSeconds(10),
                Duration.ofMinutes(1)));
  }

  private static LobbyPageQuery query(String sort, String title, String cursor) {
    return new LobbyPageQuery(sort, null, null, title, cursor);
  }

  private static RoomSummary summary(String roomId, String title, AnimeTitle animeTitle) {
    return summary(roomId, title, animeTitle, "covers/17.jpg", "banners/17.jpg");
  }

  private static RoomSummary summary(
      String roomId, String title, AnimeTitle animeTitle, String coverKey, String bannerKey) {
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    return new RoomSummary(
        roomId,
        title,
        RoomVisibility.PUBLIC,
        new RoomSummary.Anime(17, 9L, animeTitle, coverKey, bannerKey),
        new EpisodeRange(start, new EpisodeRef(4138, 2, 12)),
        start,
        HOST,
        Instant.parse("2026-09-30T00:00:00Z"),
        false);
  }

  private static LobbyEntry entry(int i, String title) {
    return new LobbyEntry(
        "r_" + i, 1_000L - i, summary("r_" + i, title, new AnimeTitle("진격의 거인", null)), i);
  }

  private static List<LobbyEntry> entries(int count, String title) {
    return IntStream.range(0, count).mapToObj(i -> entry(i, title)).toList();
  }

  @Nested
  @org.junit.jupiter.api.DisplayName("검색 없음")
  class Plain {

    @Test
    @org.junit.jupiter.api.DisplayName("정렬을 생략하면 전체 시청자 점수 집합을 내림차순으로 페이지 + 1개 읽는다")
    void readsDefaultSelection() {
      when(redis.lobbyPage(any(), any(), anyInt())).thenReturn(new LobbyPageRead(List.of(), 0));

      service.page(query(null, null, null));

      verify(redis).lobbyPage(new LobbySelection(null, null, true, true), null, 25);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("25개를 읽으면 24개를 싣고 24번째 점수로 다음 커서를 만든다")
    void cutsPageAndEncodesCursor() {
      when(redis.lobbyPage(any(), any(), anyInt()))
          .thenReturn(new LobbyPageRead(entries(25, "방"), 40));

      LobbyPageResult page = service.page(query("viewer_count_asc", null, null));

      assertThat(page.items()).hasSize(24);
      assertThat(page.total()).isEqualTo(40);
      String digest = LobbyCursor.digest(LobbySort.VIEWER_COUNT_ASC, null, null, "");
      assertThat(LobbyCursor.decode(JSON, page.nextCursor(), digest)).isEqualTo(1_000L - 23);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("고아 멤버는 싣지 않고 커서는 24번째로 훑은 멤버의 점수다")
    void skipsOrphans() {
      List<LobbyEntry> scanned = new ArrayList<>(entries(25, "방"));
      scanned.set(23, new LobbyEntry("r_23", 1_000L - 23, null, 0));
      when(redis.lobbyPage(any(), any(), anyInt())).thenReturn(new LobbyPageRead(scanned, 25));

      LobbyPageResult page = service.page(query(null, null, null));

      assertThat(page.items())
          .hasSize(23)
          .extracting(LobbyRoomResult::roomId)
          .doesNotContain("r_23");
      String digest = LobbyCursor.digest(LobbySort.DEFAULT, null, null, "");
      assertThat(LobbyCursor.decode(JSON, page.nextCursor(), digest)).isEqualTo(1_000L - 23);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("커서 점수를 배타 경계로 넘긴다")
    void passesCursorScore() {
      when(redis.lobbyPage(any(), any(), anyInt())).thenReturn(new LobbyPageRead(List.of(), 0));
      String cursor =
          LobbyCursor.encode(
              JSON, 777, LobbyCursor.digest(LobbySort.CREATED_AT_DESC, null, null, ""));

      service.page(query("created_at_desc", null, cursor));

      verify(redis).lobbyPage(new LobbySelection(null, null, false, true), 777L, 25);
    }
  }

  @Nested
  @org.junit.jupiter.api.DisplayName("검색")
  class Search {

    @Test
    @org.junit.jupiter.api.DisplayName("집합 전체에서 방제·작품명 일치만 남기고 총수는 전체 일치 수다")
    void filtersWholeSet() {
      List<LobbyEntry> scanned = new ArrayList<>(entries(30, "정주행"));
      scanned.add(new LobbyEntry("r_x", 1, summary("r_x", "같이 봐요", new AnimeTitle("예시", null)), 0));
      when(redis.lobbyScan(any())).thenReturn(scanned);

      LobbyPageResult first = service.page(query(null, "정주 행", null));
      LobbyPageResult second = service.page(query(null, "정주 행", first.nextCursor()));

      assertThat(first.items()).hasSize(24);
      assertThat(second.items()).hasSize(6);
      assertThat(second.nextCursor()).isNull();
      assertThat(first.total()).isEqualTo(30);
      assertThat(second.total()).isEqualTo(30);
      verify(redis, never()).lobbyPage(any(), any(), anyInt());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("작품명 두 언어가 없는 방은 방제로만 대조한다")
    void matchesTitleWhenAnimeUnnamed() {
      when(redis.lobbyScan(any()))
          .thenReturn(
              List.of(
                  new LobbyEntry("r_1", 1, summary("r_1", "방", new AnimeTitle(null, null)), 0),
                  new LobbyEntry("r_2", 2, summary("r_2", "방", null), 0)));

      assertThat(service.page(query(null, "진격", null)).items()).isEmpty();
      assertThat(service.page(query(null, "방", null)).items()).hasSize(2);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("정규화 뒤 51자면 400이고 Redis를 읽지 않는다")
    void rejectsLongQuery() {
      assertThatThrownBy(() -> service.page(query(null, "가".repeat(51), null)))
          .isInstanceOf(InvalidRequestException.class);
      verify(redis, never()).lobbyScan(any());
    }
  }

  @Nested
  @org.junit.jupiter.api.DisplayName("작품 후보와 닉네임")
  class FacetsAndNames {

    @Test
    @org.junit.jupiter.api.DisplayName("방 없는 작품·작품명 없는 작품을 빼고 방 수 많은 순·같으면 작품 ID 순이다")
    void ordersFacets() {
      when(redis.lobbyPage(any(), any(), anyInt())).thenReturn(new LobbyPageRead(List.of(), 0));
      when(redis.animeRoomCounts())
          .thenReturn(
              List.of(
                  new AnimeRoomCount(23, null, new AnimeTitle("예시 작품", null), 2),
                  new AnimeRoomCount(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), 2),
                  new AnimeRoomCount(5, null, new AnimeTitle("더 많은", null), 3),
                  new AnimeRoomCount(8, null, new AnimeTitle(null, null), 4),
                  new AnimeRoomCount(9, null, null, 4),
                  new AnimeRoomCount(11, null, new AnimeTitle("빈", null), 0)));

      List<LobbyAnimeResult> animes = service.page(query(null, null, null)).animes();

      assertThat(animes).extracting(LobbyAnimeResult::cowatchTitleId).containsExactly(5L, 17L, 23L);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("작품 후보에 작품 집계의 이은 가이드 작품 ID를 그대로 싣는다 — 없으면 null")
    void carriesAnimeId() {
      when(redis.lobbyPage(any(), any(), anyInt())).thenReturn(new LobbyPageRead(List.of(), 0));
      when(redis.animeRoomCounts())
          .thenReturn(
              List.of(
                  new AnimeRoomCount(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), 2),
                  new AnimeRoomCount(23, null, new AnimeTitle("예시 작품", null), 1)));

      List<LobbyAnimeResult> animes = service.page(query(null, null, null)).animes();

      assertThat(animes).extracting(LobbyAnimeResult::animeId).containsExactly(9L, null);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("해소기가 던지면 닉네임·코드를 null로 두고 응답한다")
    void survivesResolverFailure() {
      when(redis.lobbyPage(any(), any(), anyInt()))
          .thenReturn(new LobbyPageRead(entries(1, "방"), 1));
      when(names.resolve(anySet())).thenThrow(new IllegalStateException("core down"));

      LobbyRoomResult room = service.page(query(null, null, null)).items().getFirst();

      assertThat(room.host().userId()).isEqualTo(HOST);
      assertThat(room.host().nickname()).isNull();
      assertThat(room.host().nicknameCode()).isNull();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("이 페이지 방장만 한 번에 풀고 포스터 키 둘에 CDN 주소를 붙인다")
    void resolvesHostsAndCover() {
      when(redis.lobbyPage(any(), any(), anyInt()))
          .thenReturn(new LobbyPageRead(entries(3, "방"), 3));
      when(names.resolve(eq(java.util.Set.of(HOST))))
          .thenReturn(Map.of(HOST, new DisplayName(HOST, "민우", "001233")));

      LobbyRoomResult room = service.page(query(null, null, null)).items().getFirst();

      verify(names).resolve(java.util.Set.of(HOST));
      assertThat(room.host().nickname()).isEqualTo("민우");
      assertThat(room.anime().coverAssetUrl()).isEqualTo("https://asset.test/covers/17.jpg");
      assertThat(room.anime().bannerAssetUrl()).isEqualTo("https://asset.test/banners/17.jpg");
      assertThat(room.endedAt()).isNull();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("배너 키가 없는 방은 배너 자리에 목록용 주소를, 둘 다 없는 방은 null을 싣는다")
    void fallsBackToCoverForBanner() {
      AnimeTitle animeTitle = new AnimeTitle("진격의 거인", null);
      when(redis.lobbyPage(any(), any(), anyInt()))
          .thenReturn(
              new LobbyPageRead(
                  List.of(
                      new LobbyEntry(
                          "r_0", 2L, summary("r_0", "방", animeTitle, "covers/17.jpg", null), 0),
                      new LobbyEntry("r_1", 1L, summary("r_1", "방", animeTitle, null, null), 0)),
                  2));

      List<LobbyRoomResult> rooms = service.page(query(null, null, null)).items();

      assertThat(rooms.get(0).anime().bannerAssetUrl())
          .isEqualTo("https://asset.test/covers/17.jpg");
      assertThat(rooms.get(1).anime().coverAssetUrl()).isNull();
      assertThat(rooms.get(1).anime().bannerAssetUrl()).isNull();
    }
  }
}
