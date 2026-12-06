package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로비 읽기 스크립트 둘({@code lobby-page}·{@code lobby-scan})과 작품 집계 읽기 — 실제 Redis 컨테이너 위에서 생성 스크립트로 방을 만든
 * 뒤 읽는다.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다. 공유 컨테이너 주소로 연결만 따로 만든다.
 */
class LobbyReadScriptsTest {

  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final long A1 = 17;
  private static final long BASE_MS = 1_790_726_400_000L;

  private static final LobbySelection CREATED_DESC = new LobbySelection(null, null, false, true);
  private static final LobbySelection VIEWERS_DESC = new LobbySelection(null, null, true, true);
  private static final LobbySelection VIEWERS_ASC = new LobbySelection(null, null, true, false);

  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;
  private static RoomRedisRepository repository;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
    repository = new RoomRedisRepository(redis, JsonMapper.builder().build());
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void flush() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
  }

  /** i번째 방 — 1초 간격으로 생성, 방 ID는 순번이 끝에 붙는다. */
  private static String roomId(int i) {
    return "r_0192b3c45d6e7f809a1b2c3d4e5f%04x".formatted(i);
  }

  private static void createRooms(int count) {
    for (int i = 0; i < count; i++) {
      String roomId = roomId(i);
      repository.create(
          state(roomId, BASE_MS + i * 1000L), summary(roomId, BASE_MS + i * 1000L), null);
    }
  }

  private static RoomState state(String roomId, long createdAtMs) {
    return new RoomState(
        roomId,
        RoomStatus.LIVE,
        RoomVisibility.PUBLIC,
        "방 " + roomId,
        A1,
        4127,
        4138,
        HOST,
        0,
        createdAtMs,
        0);
  }

  private static RoomSummary summary(String roomId, long createdAtMs) {
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    return new RoomSummary(
        roomId,
        "방 " + roomId,
        RoomVisibility.PUBLIC,
        new RoomSummary.Anime(
            A1, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), "cover.jpg", "banner.jpg"),
        new EpisodeRange(start, new EpisodeRef(4138, 2, 12)),
        start,
        HOST,
        Instant.ofEpochMilli(createdAtMs),
        false);
  }

  private static List<String> ids(List<LobbyEntry> entries) {
    return entries.stream().map(LobbyEntry::roomId).toList();
  }

  @Nested
  @DisplayName("한 페이지")
  class Page {

    @Test
    @DisplayName("멤버·집합 점수·요약·시청자 수를 방향대로 돌려주고 집합 크기를 함께 센다")
    void returnsEntriesAndCardinality() {
      createRooms(3);
      repository.updateViewers(roomId(1), A1, RoomVisibility.PUBLIC, 7);

      LobbyPageRead page = repository.lobbyPage(CREATED_DESC, null, 25);

      assertThat(page.total()).isEqualTo(3);
      assertThat(ids(page.entries())).containsExactly(roomId(2), roomId(1), roomId(0));
      LobbyEntry newest = page.entries().getFirst();
      assertThat(newest.score()).isEqualTo((BASE_MS + 2000) * 1000 + 3);
      assertThat(newest.summary().roomId()).isEqualTo(roomId(2));
      assertThat(newest.summary().hostId()).isEqualTo(HOST);
      assertThat(page.entries().get(1).viewerCount()).isEqualTo(7);
      assertThat(page.entries().get(2).viewerCount()).isZero();
    }

    @Test
    @DisplayName("1.7e15대 생성 점수를 잘리지 않은 정수로 돌려준다")
    void keepsScoresExact() {
      createRooms(1);

      LobbyEntry entry = repository.lobbyPage(CREATED_DESC, null, 25).entries().getFirst();

      assertThat(entry.score()).isEqualTo(BASE_MS * 1000 + 1);
    }

    @Test
    @DisplayName("커서 점수는 배타 경계다 — 내림차순은 그 아래부터, 오름차순은 그 위부터")
    void cursorIsExclusive() {
      createRooms(5);
      long thirdNewest = repository.lobbyPage(CREATED_DESC, null, 25).entries().get(2).score();

      assertThat(ids(repository.lobbyPage(CREATED_DESC, thirdNewest, 25).entries()))
          .containsExactly(roomId(1), roomId(0));
      List<LobbyEntry> ascending = repository.lobbyPage(VIEWERS_ASC, null, 25).entries();
      long secondLowest = ascending.get(1).score();
      assertThat(ids(repository.lobbyPage(VIEWERS_ASC, secondLowest, 25).entries()))
          .containsExactly(
              ascending.get(2).roomId(), ascending.get(3).roomId(), ascending.get(4).roomId());
    }

    @Test
    @DisplayName("꺼낼 수만큼만 돌려주고, 끝을 넘은 커서는 빈 목록이다")
    void honorsLimitAndEnd() {
      createRooms(5);

      assertThat(repository.lobbyPage(VIEWERS_DESC, null, 2).entries()).hasSize(2);
      long last = repository.lobbyPage(VIEWERS_DESC, null, 25).entries().getLast().score();
      LobbyPageRead beyond = repository.lobbyPage(VIEWERS_DESC, last, 25);
      assertThat(beyond.entries()).isEmpty();
      assertThat(beyond.total()).isEqualTo(5);
    }

    @Test
    @DisplayName("요약이 빠진 고아 멤버도 꺼낸 수에 들고 요약 자리가 비며, 집합 크기에도 든다")
    void keepsOrphansWithNullSummary() {
      createRooms(3);
      redis.opsForHash().delete(RoomRedisKeys.SUMMARY, roomId(1));

      LobbyPageRead page = repository.lobbyPage(CREATED_DESC, null, 25);

      assertThat(ids(page.entries())).containsExactly(roomId(2), roomId(1), roomId(0));
      assertThat(page.entries().get(1).summary()).isNull();
      assertThat(page.total()).isEqualTo(3);
    }

    @Test
    @DisplayName("빈 집합이면 빈 목록과 크기 0이다")
    void emptySet() {
      LobbyPageRead page = repository.lobbyPage(VIEWERS_DESC, null, 25);

      assertThat(page.entries()).isEmpty();
      assertThat(page.total()).isZero();
    }

    @Test
    @DisplayName("작품·방 종류를 고르면 그 필터 집합만 읽는다")
    void readsChosenScope() {
      createRooms(2);

      assertThat(
              repository
                  .lobbyPage(new LobbySelection(A1, RoomVisibility.PUBLIC, true, true), null, 25)
                  .total())
          .isEqualTo(2);
      assertThat(
              repository
                  .lobbyPage(new LobbySelection(A1, RoomVisibility.PRIVATE, true, true), null, 25)
                  .total())
          .isZero();
      assertThat(repository.lobbyPage(new LobbySelection(23L, null, true, true), null, 25).total())
          .isZero();
    }
  }

  @Nested
  @DisplayName("검색용 전체 읽기")
  class Scan {

    @Test
    @DisplayName("고른 집합 전체를 방향대로 같은 항목 모양으로 돌려준다")
    void returnsWholeSetInOrder() {
      createRooms(4);
      redis.opsForHash().delete(RoomRedisKeys.SUMMARY, roomId(0));

      List<LobbyEntry> descending = repository.lobbyScan(CREATED_DESC);
      List<LobbyEntry> ascending =
          repository.lobbyScan(new LobbySelection(null, null, false, false));

      assertThat(ids(descending)).containsExactly(roomId(3), roomId(2), roomId(1), roomId(0));
      assertThat(ids(ascending)).containsExactly(roomId(0), roomId(1), roomId(2), roomId(3));
      assertThat(descending.getLast().summary()).isNull();
      assertThat(descending.getFirst().score()).isEqualTo((BASE_MS + 3000) * 1000 + 4);
    }

    @Test
    @DisplayName("빈 집합이면 빈 목록이다")
    void emptySet() {
      assertThat(repository.lobbyScan(VIEWERS_DESC)).isEmpty();
    }
  }

  @Test
  @DisplayName("작품 집계는 방 수와 이은 가이드 작품·두 언어 작품명을 함께 읽는다")
  void readsAnimeCounts() {
    createRooms(2);

    assertThat(repository.animeRoomCounts())
        .containsExactly(
            new AnimeRoomCount(A1, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), 2));
  }
}
