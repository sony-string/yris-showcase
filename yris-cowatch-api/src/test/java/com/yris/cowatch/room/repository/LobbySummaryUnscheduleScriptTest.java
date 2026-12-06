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

/**
 * 로비 요약 편성 시작 시각 지우기 스크립트 — 편성이 다른 방으로 옮겨 간 옛 방의 {@code scheduledStartsAt}만 null로 쓰고, 요약이 없으면 쓰지
 * 않는다(편성표 계약 「봇 방과 잇기」).
 */
class LobbySummaryUnscheduleScriptTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";
  private static final String OTHER_ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7d";
  private static final Instant STARTS_AT = Instant.parse("2026-10-28T12:00:00Z");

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

  /** 봇이 연 편성 방 요약 — 생성 스크립트로 쓴다. */
  private static RoomSummary scheduledSummary(String roomId) {
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    return new RoomSummary(
        roomId,
        "시계 봇 방 / \"따옴표\"",
        RoomVisibility.PUBLIC,
        new RoomSummary.Anime(
            17, 9L, new AnimeTitle("진격의 거인", null), null, "cowatch-cover/17/banner.aa.img"),
        new EpisodeRange(start, new EpisodeRef(4138, 2, 12)),
        start,
        HOST,
        Instant.parse("2026-10-28T11:40:00Z"),
        true,
        STARTS_AT);
  }

  private static void createRoom(RoomSummary summary) {
    repository.create(
        new RoomState(
            summary.roomId(),
            RoomStatus.LIVE,
            RoomVisibility.PUBLIC,
            summary.title(),
            17,
            4127,
            4138,
            HOST,
            0,
            summary.createdAt().toEpochMilli(),
            0),
        summary,
        null);
  }

  @BeforeEach
  void flushAndCreate() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    createRoom(scheduledSummary(ROOM));
  }

  private static String raw(String roomId) {
    Object value = redis.opsForHash().get(RoomRedisKeys.SUMMARY, roomId);
    return value == null ? null : value.toString();
  }

  private static RoomSummary summary(String roomId) {
    return JSON.readValue(raw(roomId), RoomSummary.class);
  }

  @Test
  @DisplayName("편성 시작 시각만 null로 쓰고 키는 남기며 나머지 칸(봇 표시 불리언·포스터 키·따옴표 방제)은 그대로다")
  void clearsOnlyScheduledStartsAt() {
    RoomSummary before = summary(ROOM);

    assertThat(repository.clearSummarySchedule(ROOM)).isEqualTo(SummaryPatch.PATCHED);

    RoomSummary after = summary(ROOM);
    assertThat(after.scheduledStartsAt()).isNull();
    assertThat(after)
        .usingRecursiveComparison()
        .ignoringFields("scheduledStartsAt")
        .isEqualTo(before);
    JsonNode written = JSON.readTree(raw(ROOM));
    assertThat(written.has("scheduledStartsAt")).as("null 칸도 남는다").isTrue();
    assertThat(written.get("scheduledStartsAt").isNull()).isTrue();
    assertThat(written.get("createdBySystem").isBoolean()).isTrue();
  }

  @Test
  @DisplayName("다른 방의 요약은 건드리지 않는다")
  void leavesOtherRooms() {
    createRoom(scheduledSummary(OTHER_ROOM));

    repository.clearSummarySchedule(ROOM);

    assertThat(summary(OTHER_ROOM).scheduledStartsAt()).isEqualTo(STARTS_AT);
  }

  @Test
  @DisplayName("이미 null이거나 칸이 없던 옛 요약이면 쓰지 않는다(SAME)")
  void skipsWhenAlreadyNull() {
    repository.clearSummarySchedule(ROOM);
    String cleared = raw(ROOM);

    assertThat(repository.clearSummarySchedule(ROOM)).isEqualTo(SummaryPatch.SAME);
    assertThat(raw(ROOM)).isEqualTo(cleared);

    String legacy =
        """
        {"roomId":"%s","title":"옛 방","visibility":"PUBLIC","anime":null,"episodeRange":null,\
        "nowEpisode":null,"hostId":"%s","createdAt":"2026-10-28T11:40:00Z"}"""
            .formatted(ROOM, HOST);
    redis.opsForHash().put(RoomRedisKeys.SUMMARY, ROOM, legacy);

    assertThat(repository.clearSummarySchedule(ROOM)).isEqualTo(SummaryPatch.SAME);
    assertThat(raw(ROOM)).isEqualTo(legacy);
  }

  @Test
  @DisplayName("요약이 없으면(끝났거나 되살아나기 전) 쓰지 않고 요약을 만들지도 않는다")
  void skipsWithoutSummary() {
    redis.opsForHash().delete(RoomRedisKeys.SUMMARY, ROOM);

    assertThat(repository.clearSummarySchedule(ROOM)).isEqualTo(SummaryPatch.ABSENT);
    assertThat(redis.opsForHash().hasKey(RoomRedisKeys.SUMMARY, ROOM)).isFalse();
  }
}
