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
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요약만 빠진 방 되살리기·고아 멤버 청소 스크립트 — 되살린 점수가 생성 때와 같은지, 겹친 복구가 집계를 두 번 올리지 않는지, 청소가 요약 있는 멤버를 건드리지 않는지.
 */
class LobbySummaryRestoreScriptTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID NEW_HOST = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";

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
    repository = new RoomRedisRepository(redis, JSON);
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  private RoomState state;
  private RoomSummary created;

  @BeforeEach
  void flushAndCreate() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    created =
        new RoomSummary(
            ROOM,
            "3기 정주행 / \"따옴표\"",
            RoomVisibility.PUBLIC,
            new RoomSummary.Anime(
                17, 9L, new AnimeTitle("진격의 거인", null), null, "cowatch-cover/17/banner.aa.img"),
            new EpisodeRange(start, new EpisodeRef(4138, 2, 12)),
            start,
            HOST,
            Instant.parse("2026-09-30T00:00:00Z"),
            false);
    state =
        new RoomState(
            ROOM,
            RoomStatus.LIVE,
            RoomVisibility.PUBLIC,
            "3기 정주행",
            17,
            4127,
            4138,
            HOST,
            0,
            1_790_726_400_123L,
            0);
    repository.create(state, created, null);
  }

  private static final List<String> SETS =
      RoomRedisKeys.scopes(17L, RoomVisibility.PUBLIC).stream()
          .flatMap(scope -> Stream.of(RoomRedisKeys.viewers(scope), RoomRedisKeys.created(scope)))
          .toList();

  private Map<String, Double> scores() {
    return SETS.stream()
        .filter(key -> redis.opsForZSet().score(key, ROOM) != null)
        .collect(Collectors.toMap(key -> key, key -> redis.opsForZSet().score(key, ROOM)));
  }

  private void dropSummary() {
    redis.opsForHash().delete(RoomRedisKeys.SUMMARY, ROOM);
    redis.opsForHash().delete(RoomRedisKeys.ANIME_COUNT, "17");
    redis.opsForHash().delete(RoomRedisKeys.ANIME_TITLE, "17");
    SETS.forEach(key -> redis.opsForZSet().remove(key, ROOM));
  }

  @Test
  @DisplayName("요약·여덟 집합·작품 집계를 생성 때와 같은 점수로 되살린다")
  void restoresWithCreateScores() {
    Map<String, Double> original = scores();
    dropSummary();

    assertThat(repository.restoreSummary(state, created)).isEqualTo(SummaryRestore.RESTORED);

    assertThat(original).hasSize(8);
    assertThat(scores()).isEqualTo(original);
    long seq =
        Long.parseLong(redis.opsForHash().get(RoomRedisKeys.info(ROOM), "lobbySeq").toString());
    assertThat(redis.opsForZSet().score(RoomRedisKeys.created("all"), ROOM))
        .isEqualTo(1_790_726_400_123_000d + seq % 1000);
    assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
    assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_TITLE, "17"))
        .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":null}}");
    assertThat(
            JSON.readValue(
                redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM).toString(), RoomSummary.class))
        .as("넘긴 요약 그대로 — 배너 키와 null 목록용 키 포함")
        .isEqualTo(created);
  }

  @Test
  @DisplayName("전체 시청자 점수 집합에 남은 점수가 있으면 그 점수로 나머지 시청자 집합을 채운다")
  void keepsExistingViewerScore() {
    dropSummary();
    redis.opsForZSet().add(RoomRedisKeys.viewers("all"), ROOM, 30_000_042d);

    repository.restoreSummary(state, created);

    for (String scope : RoomRedisKeys.scopes(17L, RoomVisibility.PUBLIC)) {
      assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(scope), ROOM))
          .as(scope)
          .isEqualTo(30_000_042d);
    }
  }

  @Test
  @DisplayName("요약이 이미 있으면 아무것도 쓰지 않아 작품 집계가 두 번 오르지 않는다")
  void skipsExistingSummary() {
    assertThat(repository.restoreSummary(state, created)).isEqualTo(SummaryRestore.EXISTS);

    assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
  }

  @Test
  @DisplayName("방 상태가 없으면 요약·집합·작품 집계를 쓰지 않는다")
  void skipsWithoutState() {
    dropSummary();
    redis.delete(RoomRedisKeys.info(ROOM));

    assertThat(repository.restoreSummary(state, created)).isEqualTo(SummaryRestore.ABSENT);

    assertThat(redis.opsForHash().hasKey(RoomRedisKeys.SUMMARY, ROOM)).isFalse();
    assertThat(scores()).isEmpty();
    assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isNull();
  }

  @Test
  @DisplayName("고아 청소는 요약 없는 멤버만 모든 필터 집합에서 빼고, 요약 있는 방은 남긴다")
  void sweepsOnlyOrphans() {
    String orphan = "r_0192b3c45d6e7f809a1b2c3d4e5f6aff";
    SETS.forEach(key -> redis.opsForZSet().add(key, orphan, 1));

    List<String> removed = repository.sweepOrphans();

    assertThat(removed).hasSize(8).containsOnly(orphan);
    assertThat(SETS).allSatisfy(key -> assertThat(redis.opsForZSet().score(key, orphan)).isNull());
    assertThat(scores()).hasSize(8);
  }
}
