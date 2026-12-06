package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 비회원 명부 — 이름을 14일 보관하고, 명부에 없는 번호(회원)는 결과에서 뺀다. 실제 Redis 컨테이너에 둔다. */
class GuestDirectoryTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-000000000001");

  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  private GuestDirectory directory;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void setUp() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    directory = new GuestDirectory(redis, JSON);
  }

  @Test
  @DisplayName("남긴 비회원만 이름으로 돌려주고 회원 번호는 뺀다")
  void returnsOnlyRememberedGuests() {
    directory.remember(new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"));

    Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
        directory.names(Set.of(GUEST, MEMBER));

    assertThat(names)
        .containsExactly(
            Map.entry(
                GUEST, new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213")));
  }

  @Test
  @DisplayName("보관 기한은 14일이고 다시 남기면 처음부터 센다")
  void keepsFourteenDaysAndRestarts() {
    directory.remember(new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"));
    redis.expire(GuestDirectory.KEY_PREFIX + GUEST, Duration.ofDays(1));

    directory.remember(new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"));

    assertThat(redis.getExpire(GuestDirectory.KEY_PREFIX + GUEST))
        .isGreaterThan(Duration.ofDays(13).toSeconds())
        .isLessThanOrEqualTo(Duration.ofDays(14).toSeconds());
  }

  @Test
  @DisplayName("형식이 틀린 값은 명부에 없는 것으로 본다")
  void ignoresUnparsableValues() {
    redis.opsForValue().set(GuestDirectory.KEY_PREFIX + GUEST, "not-json");
    redis.opsForValue().set(GuestDirectory.KEY_PREFIX + MEMBER, "{\"nickname\":1}");

    assertThat(directory.names(List.of(GUEST, MEMBER))).isEmpty();
  }

  @Test
  @DisplayName("빈 목록은 Redis를 부르지 않고 빈 결과다")
  void emptyInput() {
    assertThat(directory.names(List.of())).isEmpty();
  }
}
