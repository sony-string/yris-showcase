package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 로비 요약 고치기 스크립트 — 방장은 스크립트 안에서 읽은 방 상태로, 회차는 넘긴 값으로, 요약·방 상태가 없으면 쓰지 않는다. */
class LobbySummaryPatchScriptTest {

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

  @BeforeEach
  void flushAndCreate() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    RoomSummary summary =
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
    repository.create(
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
            0),
        summary,
        null);
  }

  private RoomSummary summary() {
    return JSON.readValue(
        redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM).toString(), RoomSummary.class);
  }

  @Test
  @DisplayName("방장은 방 상태 hash의 지금 방장으로 쓰고 나머지 칸은 그대로다")
  void patchesHostFromState() {
    RoomSummary before = summary();
    redis.opsForHash().put(RoomRedisKeys.info(ROOM), "hostId", NEW_HOST.toString());

    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.PATCHED);

    assertThat(summary()).usingRecursiveComparison().ignoringFields("hostId").isEqualTo(before);
    assertThat(summary().hostId()).isEqualTo(NEW_HOST);
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 13 — 봇이 연 방 요약의 방장을 바꿔도 createdBySystem은 불리언 true 그대로다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void keepsCreatedBySystemOnHostPatch() {
    RoomSummary botRoom =
        new RoomSummary(
            summary().roomId(),
            summary().title(),
            summary().visibility(),
            summary().anime(),
            summary().episodeRange(),
            summary().nowEpisode(),
            summary().hostId(),
            summary().createdAt(),
            true);
    redis.opsForHash().put(RoomRedisKeys.SUMMARY, ROOM, JSON.writeValueAsString(botRoom));
    redis.opsForHash().put(RoomRedisKeys.info(ROOM), "hostId", NEW_HOST.toString());

    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.PATCHED);

    JsonNode written =
        JSON.readTree(redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM).toString());
    assertThat(written.get("createdBySystem").isBoolean()).as("불리언으로 남는다").isTrue();
    assertThat(written.get("createdBySystem").asBoolean()).isTrue();
    assertThat(written.get("hostId").asString()).isEqualTo(NEW_HOST.toString());
  }

  @Test
  @DisplayName("편성 방 요약의 방장·회차를 고쳐도 편성 시작 시각은 같은 ISO 문자열로 남고, 편성 방이 아닌 요약의 null도 null로 남는다")
  void keepsScheduledStartsAtOnPatch() {
    Instant startsAt = Instant.parse("2026-10-28T12:00:00Z");
    RoomSummary plain = summary();
    RoomSummary scheduled =
        new RoomSummary(
            plain.roomId(),
            plain.title(),
            plain.visibility(),
            plain.anime(),
            plain.episodeRange(),
            plain.nowEpisode(),
            plain.hostId(),
            plain.createdAt(),
            true,
            startsAt);
    redis.opsForHash().put(RoomRedisKeys.info(ROOM), "hostId", NEW_HOST.toString());

    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.PATCHED);
    JsonNode nullKept =
        JSON.readTree(redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM).toString());
    assertThat(nullKept.has("scheduledStartsAt")).as("null 칸도 남는다").isTrue();
    assertThat(nullKept.get("scheduledStartsAt").isNull()).isTrue();

    // 편성 방 요약은 옛 방장(HOST)이라 방 상태의 새 방장(NEW_HOST)으로 다시 고쳐진다.
    redis.opsForHash().put(RoomRedisKeys.SUMMARY, ROOM, JSON.writeValueAsString(scheduled));
    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.PATCHED);
    assertThat(repository.patchSummaryEpisode(ROOM, new EpisodeRef(4128, 2, 2)))
        .isEqualTo(SummaryPatch.PATCHED);

    JsonNode written =
        JSON.readTree(redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM).toString());
    assertThat(written.get("scheduledStartsAt").asString()).isEqualTo("2026-10-28T12:00:00Z");
    assertThat(summary().scheduledStartsAt()).isEqualTo(startsAt);
    assertThat(summary().nowEpisode()).isEqualTo(new EpisodeRef(4128, 2, 2));
  }

  @Test
  @DisplayName("방장이 이미 같으면 쓰지 않는다")
  void skipsSameHost() {
    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.SAME);
  }

  @Test
  @DisplayName("방 상태 hash가 없으면 방장을 쓰지 않는다")
  void skipsWithoutState() {
    redis.delete(RoomRedisKeys.info(ROOM));

    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.NO_STATE);
    assertThat(summary().hostId()).isEqualTo(HOST);
  }

  @Test
  @DisplayName("요약이 없으면 쓰지 않고 요약을 만들지도 않는다")
  void skipsWithoutSummary() {
    redis.opsForHash().delete(RoomRedisKeys.SUMMARY, ROOM);

    assertThat(repository.patchSummaryHost(ROOM)).isEqualTo(SummaryPatch.ABSENT);
    assertThat(repository.patchSummaryEpisode(ROOM, new EpisodeRef(4131, 2, 5)))
        .isEqualTo(SummaryPatch.ABSENT);
    assertThat(redis.opsForHash().hasKey(RoomRedisKeys.SUMMARY, ROOM)).isFalse();
  }

  @Test
  @DisplayName("지금 회차를 넘긴 값으로 바꾼다")
  void patchesEpisode() {
    assertThat(repository.patchSummaryEpisode(ROOM, new EpisodeRef(4131, 2, 5)))
        .isEqualTo(SummaryPatch.PATCHED);

    assertThat(summary().nowEpisode()).isEqualTo(new EpisodeRef(4131, 2, 5));
    assertThat(summary().title()).isEqualTo("3기 정주행 / \"따옴표\"");
  }

  @Test
  @DisplayName("요약을 풀어 다시 써도 포스터 키 두 칸이 그대로 남는다 — 값이 있는 배너 키와 null인 목록용 키 모두")
  void keepsPosterKeys() {
    repository.patchSummaryEpisode(ROOM, new EpisodeRef(4131, 2, 5));

    assertThat(summary().anime())
        .isEqualTo(
            new RoomSummary.Anime(
                17, 9L, new AnimeTitle("진격의 거인", null), null, "cowatch-cover/17/banner.aa.img"));
  }
}
