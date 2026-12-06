package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.TestcontainersConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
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

/**
 * 비회원의 방 이름 — 방마다 새로 받아 14일 보관하고, 같은 방에 다시 들어오면 그 이름을 그대로 쓴다. 받지 못하면 토큰의 이름을 그 방 이름으로 남긴다. 실제 Redis
 * 컨테이너에 둔다.
 */
class GuestRoomNamingTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final String ROOM_A = "r_00000000000070008000000000000101";
  private static final String ROOM_B = "r_00000000000070008000000000000102";
  private static final com.yris.cowatch.common.profile.DisplayName TOKEN =
      new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213");

  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  private final GuestNicknameIssuer issuer = mock(GuestNicknameIssuer.class);
  private GuestRoomNames names;
  private GuestRoomNaming naming;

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
    names = new GuestRoomNames(redis, JSON);
    naming = new GuestRoomNaming(names, issuer);
  }

  private static com.yris.cowatch.common.profile.DisplayName name(String nickname, String code) {
    return new com.yris.cowatch.common.profile.DisplayName(GUEST, nickname, code);
  }

  @Test
  @DisplayName("같은 비회원이 방 A와 방 B에서 다른 이름을 받고, A에 다시 들어오면 발급 없이 A의 이름을 그대로 쓴다")
  void namesPerRoomAndKeepsOnRejoin() {
    when(issuer.issue(GUEST, "ko-KR"))
        .thenReturn(Optional.of(name("배고픈수달", "120001")))
        .thenReturn(Optional.of(name("신난펭귄", "120002")));

    com.yris.cowatch.common.profile.DisplayName inA = naming.assign(ROOM_A, TOKEN, "ko-KR", true);
    com.yris.cowatch.common.profile.DisplayName inB = naming.assign(ROOM_B, TOKEN, "ko-KR", true);
    com.yris.cowatch.common.profile.DisplayName againA =
        naming.assign(ROOM_A, TOKEN, "ko-KR", false);

    assertThat(inA).isEqualTo(name("배고픈수달", "120001"));
    assertThat(inB).isEqualTo(name("신난펭귄", "120002"));
    assertThat(againA).isEqualTo(inA);
    verify(issuer, times(2)).issue(any(), anyString());
    assertThat(names.names(ROOM_A, List.of(GUEST, MEMBER))).containsOnlyKeys(GUEST);
    assertThat(names.names(ROOM_A, List.of(GUEST)).get(GUEST)).isEqualTo(inA);
  }

  @Test
  @DisplayName("방 이름은 14일 보관하고, 다시 들어오면 보관 기한을 처음부터 다시 센다")
  void keepsForFourteenDaysAndRefreshes() {
    when(issuer.issue(any(), any())).thenReturn(Optional.of(name("배고픈수달", "120001")));
    naming.assign(ROOM_A, TOKEN, null, true);
    String key = GuestRoomNames.KEY_PREFIX + ROOM_A + ":" + GUEST;
    redis.expire(key, Duration.ofDays(1));

    naming.assign(ROOM_A, TOKEN, null, false);

    assertThat(redis.getExpire(key)).isGreaterThan(Duration.ofDays(13).toSeconds());
  }

  @Test
  @DisplayName("새 이름을 받지 못하면 토큰의 이름을 그 방 이름으로 남기고, 그 뒤 다시 들어와도 바꾸지 않는다")
  void fallsBackToTokenNameAndKeepsIt() {
    when(issuer.issue(any(), any()))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(name("배고픈수달", "120001")));

    assertThat(naming.assign(ROOM_A, TOKEN, "ko", true)).isEqualTo(TOKEN);
    assertThat(naming.assign(ROOM_A, TOKEN, "ko", false)).isEqualTo(TOKEN);

    verify(issuer, times(1)).issue(any(), any());
    assertThat(names.names(ROOM_A, List.of(GUEST)).get(GUEST)).isEqualTo(TOKEN);
  }

  @Test
  @DisplayName("이미 참여자인데 그 방 이름이 없으면 새로 받지 않고, 그동안 보이던 토큰의 이름을 그 방 이름으로 남긴다")
  void keepsShownNameForExistingParticipant() {
    assertThat(naming.assign(ROOM_A, TOKEN, "ko-KR", false)).isEqualTo(TOKEN);

    verify(issuer, never()).issue(any(), any());
    assertThat(names.names(ROOM_A, List.of(GUEST)).get(GUEST)).isEqualTo(TOKEN);
  }

  @Test
  @DisplayName("실시간 연결이 부르는 기한 갱신은 이름이 있을 때만 14일로 다시 걸고, 없으면 아무것도 만들지 않는다")
  void refreshesOnlyExistingName() {
    when(issuer.issue(any(), any())).thenReturn(Optional.of(name("배고픈수달", "120001")));
    naming.assign(ROOM_A, TOKEN, null, true);
    String key = GuestRoomNames.KEY_PREFIX + ROOM_A + ":" + GUEST;
    redis.expire(key, Duration.ofDays(1));

    assertThat(naming.refresh(ROOM_A, GUEST)).isTrue();
    assertThat(naming.refresh(ROOM_B, GUEST)).isFalse();

    assertThat(redis.getExpire(key)).isGreaterThan(Duration.ofDays(13).toSeconds());
    assertThat(redis.hasKey(GuestRoomNames.KEY_PREFIX + ROOM_B + ":" + GUEST)).isFalse();
  }

  @Test
  @DisplayName("이미 그 방 이름이 있으면 겹친 입장의 새 이름으로 덮지 않는다")
  void keepsFirstNameOnRace() {
    names.keep(ROOM_A, name("배고픈수달", "120001"));

    assertThat(names.keep(ROOM_A, name("신난펭귄", "120002"))).isEqualTo(name("배고픈수달", "120001"));
  }

  @Test
  @DisplayName("Redis를 읽지 못하면 발급하지 않고 토큰의 이름을 돌려준다")
  void returnsTokenNameWhenRedisFails() {
    GuestRoomNames broken = mock(GuestRoomNames.class);
    when(broken.touch(any(), any())).thenThrow(new IllegalStateException("redis down"));

    assertThat(new GuestRoomNaming(broken, issuer).assign(ROOM_A, TOKEN, "ko", true))
        .isEqualTo(TOKEN);

    verify(issuer, never()).issue(any(), any());
  }
}
