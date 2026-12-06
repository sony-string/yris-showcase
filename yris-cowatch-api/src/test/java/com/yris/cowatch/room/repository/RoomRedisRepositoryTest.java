package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 Redis 스크립트 열한 개 — 실제 Redis 컨테이너 위에서 스크립트 하나씩 돌려 키에 남은 것을 본다.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다. 공유 컨테이너 주소로 연결만 따로 만든다.
 */
class RoomRedisRepositoryTest {

  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID KICKED = UUID.fromString("00000000-0000-7000-8000-000000000004");
  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";
  private static final String ROOM_2 = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7d";
  private static final long TITLE = 17;
  private static final long CREATED_AT_MS = 1_790_726_400_123L;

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

  @Nested
  @DisplayName("생성")
  class Create {

    @Test
    @DisplayName("상태·참여자·입장 순서·요약·필터 집합 여덟 개·작품 집계를 한 번에 쓴다")
    void writesEverything() {
      assertThat(repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null))
          .isTrue();

      Map<Object, Object> info = redis.opsForHash().entries(RoomRedisKeys.info(ROOM));
      assertThat(info)
          .containsEntry("status", "LIVE")
          .containsEntry("visibility", "PUBLIC")
          .containsEntry("hostId", HOST.toString())
          .containsEntry("hostVersion", "0")
          .containsEntry("createdAt", Long.toString(CREATED_AT_MS))
          .containsEntry("lobbySeq", "1");
      assertThat(redis.opsForSet().members(RoomRedisKeys.members(ROOM)))
          .containsExactly(HOST.toString());
      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), HOST.toString()))
          .isEqualTo((double) CREATED_AT_MS);
      JsonNode summary = summaryOf(ROOM);
      assertThat(summary.get("hostId").asString()).isEqualTo(HOST.toString());
      assertThat(summary.get("anime").get("coverAssetKey").asString()).isEqualTo("cover.jpg");
      assertThat(summary.get("anime").get("bannerAssetKey").asString()).isEqualTo("banner.jpg");
      for (String scope : RoomRedisKeys.scopes(TITLE, RoomVisibility.PUBLIC)) {
        assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(scope), ROOM)).isEqualTo(1d);
        assertThat(redis.opsForZSet().score(RoomRedisKeys.created(scope), ROOM))
            .isEqualTo(CREATED_AT_MS * 1000d + 1);
      }
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_TITLE, "17"))
          .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
    }

    @Test
    @DisplayName("생성 점수는 16자리 정수를 반올림하지 않고 그대로 담는다")
    void keepsCreatedScoreExact() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(redis.opsForZSet().score(RoomRedisKeys.created(RoomRedisKeys.ALL), ROOM))
          .isEqualTo(1_790_726_400_123_001d);
    }

    @Test
    @DisplayName("방 상태가 이미 있으면 아무것도 쓰지 않고 false다")
    void skipsExisting() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null))
          .isFalse();

      assertThat(redis.opsForValue().get(RoomRedisKeys.SEQ)).isEqualTo("1");
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
    }

    @Test
    @DisplayName("같은 ms에 만든 두 방도 생성 점수가, 같은 시청자 수의 두 방도 시청자 점수가 서로 다르다")
    void breaksTiesWithSequence() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.create(state(ROOM_2, RoomVisibility.PUBLIC), summary(ROOM_2), null);

      String created = RoomRedisKeys.created(RoomRedisKeys.ALL);
      String viewers = RoomRedisKeys.viewers(RoomRedisKeys.ALL);
      assertThat(redis.opsForZSet().score(created, ROOM))
          .isNotEqualTo(redis.opsForZSet().score(created, ROOM_2));
      assertThat(redis.opsForZSet().score(viewers, ROOM))
          .isNotEqualTo(redis.opsForZSet().score(viewers, ROOM_2));
    }
  }

  @Nested
  @DisplayName("복구")
  class Restore {

    @Test
    @DisplayName("참여자·강퇴·입장 순서를 쓰고, 입장 순서에는 넘긴 참여자만 들어간다")
    void writesMembership() {
      boolean restored =
          repository.restore(
              state(ROOM, RoomVisibility.PUBLIC),
              summary(ROOM),
              List.of(HOST, GUEST),
              List.of(KICKED),
              Map.of(HOST, CREATED_AT_MS, GUEST, CREATED_AT_MS + 5),
              null);

      assertThat(restored).isTrue();
      assertThat(redis.opsForSet().members(RoomRedisKeys.members(ROOM)))
          .containsExactlyInAnyOrder(HOST.toString(), GUEST.toString());
      assertThat(redis.opsForSet().members(RoomRedisKeys.kicked(ROOM)))
          .containsExactly(KICKED.toString());
      assertThat(redis.opsForZSet().range(RoomRedisKeys.joinOrder(ROOM), 0, -1))
          .containsExactly(HOST.toString(), GUEST.toString());
      assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(RoomRedisKeys.ALL), ROOM))
          .isEqualTo(1d);
    }

    @Test
    @DisplayName("RDS의 방장·버전과 요약·작품 집계·생성 점수까지 되살린다")
    void writesStateFromRow() {
      RoomState fromRow =
          new RoomState(
              ROOM,
              RoomStatus.LIVE,
              RoomVisibility.PUBLIC,
              "3기 정주행",
              TITLE,
              4127,
              4138,
              GUEST,
              3,
              CREATED_AT_MS,
              0);

      repository.restore(
          fromRow,
          summary(ROOM),
          List.of(HOST, GUEST),
          List.of(),
          Map.of(HOST, CREATED_AT_MS),
          null);

      assertThat(repository.findState(ROOM).orElseThrow())
          .extracting(RoomState::hostId, RoomState::hostVersion, RoomState::lobbySeq)
          .containsExactly(GUEST, 3L, 1L);
      assertThat(redis.opsForHash().hasKey(RoomRedisKeys.SUMMARY, ROOM)).isTrue();
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_TITLE, "17"))
          .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
      for (String scope : RoomRedisKeys.scopes(TITLE, RoomVisibility.PUBLIC)) {
        assertThat(redis.opsForZSet().score(RoomRedisKeys.created(scope), ROOM))
            .isEqualTo(CREATED_AT_MS * 1000d + 1);
      }
    }

    @Test
    @DisplayName("방 상태가 이미 있으면 되살리지 않고 작품 집계도 올리지 않는다")
    void skipsExisting() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      boolean restored =
          repository.restore(
              state(ROOM, RoomVisibility.PUBLIC),
              summary(ROOM),
              List.of(HOST),
              List.of(),
              Map.of(),
              null);

      assertThat(restored).isFalse();
      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
    }
  }

  @Nested
  @DisplayName("입장")
  class Join {

    @Test
    @DisplayName("방 상태가 없으면 MISSING이다")
    void missing() {
      assertThat(repository.join(ROOM, GUEST, 1, true)).isEqualTo(JoinOutcome.MISSING);
    }

    @Test
    @DisplayName("새 사용자는 NEW로 참여자와 입장 순서에 들어간다")
    void newMember() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(repository.join(ROOM, GUEST, CREATED_AT_MS + 10, true)).isEqualTo(JoinOutcome.NEW);

      assertThat(repository.isMember(ROOM, GUEST)).isTrue();
      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), GUEST.toString()))
          .isEqualTo((double) (CREATED_AT_MS + 10));
    }

    @Test
    @DisplayName("이미 참여자면 EXISTING이고 첫 입장 시각을 덮지 않는다")
    void existingMember() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.join(ROOM, GUEST, CREATED_AT_MS + 10, true);

      assertThat(repository.join(ROOM, GUEST, CREATED_AT_MS + 99, true))
          .isEqualTo(JoinOutcome.EXISTING);

      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), GUEST.toString()))
          .isEqualTo((double) (CREATED_AT_MS + 10));
    }

    @Test
    @DisplayName("강퇴 set에 있는 사용자는 KICKED이고 참여자와 강퇴 set에 동시에 들지 않는다")
    void kickedStaysOut() {
      repository.restore(
          state(ROOM, RoomVisibility.PUBLIC),
          summary(ROOM),
          List.of(HOST),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS),
          null);

      assertThat(repository.join(ROOM, KICKED, CREATED_AT_MS + 10, true))
          .isEqualTo(JoinOutcome.KICKED);

      assertThat(repository.isMember(ROOM, KICKED)).isFalse();
      assertThat(repository.isKicked(ROOM, KICKED)).isTrue();
      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), KICKED.toString()))
          .isNull();
    }
  }

  @Nested
  @DisplayName("강퇴")
  class Kick {

    private final UUID stranger = UUID.fromString("00000000-0000-7000-8000-000000000009");

    @BeforeEach
    void openRoom() {
      repository.restore(
          state(ROOM, RoomVisibility.PUBLIC),
          summary(ROOM),
          List.of(HOST, GUEST, OTHER),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS, GUEST, CREATED_AT_MS + 1, OTHER, CREATED_AT_MS + 2),
          null);
    }

    @Test
    @DisplayName("방 상태가 없으면 MISSING이다")
    void missing() {
      assertThat(repository.kick(ROOM_2, HOST, GUEST)).isEqualTo(KickOutcome.MISSING);
    }

    @Test
    @DisplayName("방장이 아니면 대상이 참여자·강퇴자·비참여자 누구든 NOT_HOST이고 아무것도 바꾸지 않는다")
    void notHostBeforeTarget() {
      Map<String, Object> before = roomAndLobby();

      for (UUID requester : List.of(GUEST, KICKED, stranger)) {
        for (UUID target : List.of(OTHER, KICKED, stranger)) {
          if (!requester.equals(target)) {
            assertThat(repository.kick(ROOM, requester, target)).isEqualTo(KickOutcome.NOT_HOST);
          }
        }
      }

      assertThat(roomAndLobby()).isEqualTo(before);
    }

    @Test
    @DisplayName("방장이 자신을 지정하면 SELF이고 아무것도 바꾸지 않는다")
    void self() {
      Map<String, Object> before = roomAndLobby();

      assertThat(repository.kick(ROOM, HOST, HOST)).isEqualTo(KickOutcome.SELF);

      assertThat(roomAndLobby()).isEqualTo(before);
    }

    @Test
    @DisplayName("이미 강퇴된 대상은 ALREADY_KICKED이고 아무것도 바꾸지 않는다")
    void alreadyKicked() {
      Map<String, Object> before = roomAndLobby();

      assertThat(repository.kick(ROOM, HOST, KICKED)).isEqualTo(KickOutcome.ALREADY_KICKED);

      assertThat(roomAndLobby()).isEqualTo(before);
    }

    @Test
    @DisplayName("참여한 적 없는 대상은 NOT_MEMBER이고 아무것도 바꾸지 않는다")
    void notMember() {
      Map<String, Object> before = roomAndLobby();

      assertThat(repository.kick(ROOM, HOST, stranger)).isEqualTo(KickOutcome.NOT_MEMBER);

      assertThat(roomAndLobby()).isEqualTo(before);
    }

    @Test
    @DisplayName("참여자는 KICKED로 참여자·입장 순서에서 빠지고 강퇴 set에 들며, 방장 버전·요약·필터 집합·작품 집계는 그대로다")
    void kicksMember() {
      Map<String, Object> lobbyBefore = lobby();
      Map<Object, Object> infoBefore = redis.opsForHash().entries(RoomRedisKeys.info(ROOM));

      assertThat(repository.kick(ROOM, HOST, GUEST)).isEqualTo(KickOutcome.KICKED);

      assertThat(redis.opsForSet().members(RoomRedisKeys.members(ROOM)))
          .containsExactlyInAnyOrder(HOST.toString(), OTHER.toString());
      assertThat(redis.opsForSet().members(RoomRedisKeys.kicked(ROOM)))
          .containsExactlyInAnyOrder(KICKED.toString(), GUEST.toString());
      assertThat(redis.opsForZSet().range(RoomRedisKeys.joinOrder(ROOM), 0, -1))
          .containsExactly(HOST.toString(), OTHER.toString());
      assertThat(redis.opsForHash().entries(RoomRedisKeys.info(ROOM))).isEqualTo(infoBefore);
      assertThat(lobby()).isEqualTo(lobbyBefore);
    }

    @Test
    @DisplayName("강퇴 뒤 입장은 KICKED이고 강퇴 set에만 남는다")
    void joinAfterKick() {
      assertThat(repository.kick(ROOM, HOST, OTHER)).isEqualTo(KickOutcome.KICKED);

      assertThat(repository.join(ROOM, OTHER, CREATED_AT_MS + 50, true))
          .isEqualTo(JoinOutcome.KICKED);

      assertKickedOnly(OTHER);
    }

    @Test
    @DisplayName("입장(EXISTING) 뒤 강퇴도 강퇴 뒤 입장과 같은 끝 상태다 — 참여자·강퇴 set에 동시에 들지 않는다")
    void kickAfterJoin() {
      assertThat(repository.join(ROOM, GUEST, CREATED_AT_MS + 60, true))
          .isEqualTo(JoinOutcome.EXISTING);

      assertThat(repository.kick(ROOM, HOST, GUEST)).isEqualTo(KickOutcome.KICKED);

      assertKickedOnly(GUEST);
    }

    private void assertKickedOnly(UUID userId) {
      assertThat(repository.isKicked(ROOM, userId)).isTrue();
      assertThat(repository.isMember(ROOM, userId)).isFalse();
      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), userId.toString()))
          .isNull();
    }

    private Map<String, Object> roomAndLobby() {
      Map<String, Object> state = new LinkedHashMap<>(lobby());
      state.put("info", redis.opsForHash().entries(RoomRedisKeys.info(ROOM)));
      state.put("members", redis.opsForSet().members(RoomRedisKeys.members(ROOM)));
      state.put("kicked", redis.opsForSet().members(RoomRedisKeys.kicked(ROOM)));
      state.put(
          "joinOrder", redis.opsForZSet().rangeWithScores(RoomRedisKeys.joinOrder(ROOM), 0, -1));
      return state;
    }

    /** 로비 요약·필터 집합 점수·작품 집계 — 강퇴가 건드리지 않아야 하는 것. */
    private Map<String, Object> lobby() {
      Map<String, Object> lobby = new LinkedHashMap<>();
      lobby.put("summary", redis.opsForHash().get(RoomRedisKeys.SUMMARY, ROOM));
      for (String scope : RoomRedisKeys.scopes(TITLE, RoomVisibility.PUBLIC)) {
        lobby.put("viewers:" + scope, redis.opsForZSet().score(RoomRedisKeys.viewers(scope), ROOM));
        lobby.put("created:" + scope, redis.opsForZSet().score(RoomRedisKeys.created(scope), ROOM));
      }
      lobby.put("animeCount", redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17"));
      return lobby;
    }
  }

  @Nested
  @DisplayName("비번방")
  class PrivateRoom {

    private static final String HASH =
        "$2a$10$abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ012";

    @Test
    @DisplayName("비번방 생성은 입장 코드 해시를 방 상태에 쓴다")
    void createWritesHashForPrivate() {
      repository.create(state(ROOM, RoomVisibility.PRIVATE), summary(ROOM), HASH);

      assertThat(redis.opsForHash().get(RoomRedisKeys.info(ROOM), "joinCodeHash")).isEqualTo(HASH);
    }

    @Test
    @DisplayName("공개방 생성은 해시 필드를 쓰지 않는다")
    void createSkipsHashForPublic() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(redis.opsForHash().hasKey(RoomRedisKeys.info(ROOM), "joinCodeHash")).isFalse();
    }

    @Test
    @DisplayName("비번방 복구는 넘긴 RDS 해시를 방 상태에 다시 쓴다")
    void restoreWritesHash() {
      repository.restore(
          state(ROOM, RoomVisibility.PRIVATE),
          summary(ROOM),
          List.of(HOST),
          List.of(),
          Map.of(HOST, CREATED_AT_MS),
          HASH);

      assertThat(redis.opsForHash().get(RoomRedisKeys.info(ROOM), "joinCodeHash")).isEqualTo(HASH);
    }

    @Test
    @DisplayName("방 상태 읽기는 해시를 뺀 필드만 읽는다")
    void findStateSkipsHash() {
      repository.create(state(ROOM, RoomVisibility.PRIVATE), summary(ROOM), HASH);

      assertThat(repository.findState(ROOM))
          .hasValueSatisfying(
              state -> {
                assertThat(state.visibility()).isEqualTo(RoomVisibility.PRIVATE);
                assertThat(state.toString()).doesNotContain(HASH);
              });
    }

    @Test
    @DisplayName("입장 판정 읽기는 상태·종류·해시와 강퇴되지 않았음을 돌려준다")
    void readsJoinGate() {
      restoreWithKicked();

      assertThat(repository.joinGate(ROOM, GUEST))
          .contains(new JoinGate(RoomStatus.LIVE, RoomVisibility.PRIVATE, HASH, false));
    }

    @Test
    @DisplayName("강퇴 set에 있는 사용자의 입장 판정 읽기는 강퇴됨이다")
    void readsKickedInJoinGate() {
      restoreWithKicked();

      assertThat(repository.joinGate(ROOM, KICKED).orElseThrow().kicked()).isTrue();
    }

    @Test
    @DisplayName("입장 판정 읽기 결과의 문자열은 해시를 ***로 가린다")
    void masksHashInJoinGateString() {
      restoreWithKicked();

      assertThat(repository.joinGate(ROOM, GUEST).orElseThrow().toString())
          .doesNotContain(HASH)
          .contains("joinCodeHash=***");
    }

    @Test
    @DisplayName("방 상태가 없으면 입장 판정 읽기는 빈 값이다")
    void emptyGateWithoutState() {
      assertThat(repository.joinGate(ROOM_2, GUEST)).isEmpty();
    }

    private void restoreWithKicked() {
      repository.restore(
          state(ROOM, RoomVisibility.PRIVATE),
          summary(ROOM),
          List.of(HOST),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS),
          HASH);
    }

    @Test
    @DisplayName("공개방의 입장 판정 읽기는 해시가 null이다")
    void publicGateHasNoHash() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(repository.joinGate(ROOM, GUEST).orElseThrow().joinCodeHash()).isNull();
    }
  }

  @Nested
  @DisplayName("새 참여 불허 입장")
  class JoinWithoutNew {

    @BeforeEach
    void openPrivateRoom() {
      repository.restore(
          state(ROOM, RoomVisibility.PRIVATE),
          summary(ROOM),
          List.of(HOST),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS),
          "hash");
    }

    @Test
    @DisplayName("비참여자는 CODE_REQUIRED이고 참여자 set·입장 순서에 아무것도 쓰지 않는다")
    void rejectsOutsider() {
      assertThat(repository.join(ROOM, GUEST, CREATED_AT_MS + 10, false))
          .isEqualTo(JoinOutcome.CODE_REQUIRED);

      assertThat(redis.opsForSet().members(RoomRedisKeys.members(ROOM)))
          .containsExactly(HOST.toString());
      assertThat(redis.opsForZSet().score(RoomRedisKeys.joinOrder(ROOM), GUEST.toString()))
          .isNull();
    }

    @Test
    @DisplayName("참여자는 EXISTING이다")
    void existingForMember() {
      assertThat(repository.join(ROOM, HOST, CREATED_AT_MS + 10, false))
          .isEqualTo(JoinOutcome.EXISTING);
    }

    @Test
    @DisplayName("강퇴자는 KICKED다")
    void kickedForKicked() {
      assertThat(repository.join(ROOM, KICKED, CREATED_AT_MS + 10, false))
          .isEqualTo(JoinOutcome.KICKED);
    }

    @Test
    @DisplayName("방 상태가 없으면 MISSING이다")
    void missingWithoutState() {
      assertThat(repository.join(ROOM_2, GUEST, CREATED_AT_MS + 10, false))
          .isEqualTo(JoinOutcome.MISSING);
    }
  }

  @Nested
  @DisplayName("입장 코드 시도 횟수")
  class JoinAttempts {

    private static final Duration WINDOW = Duration.ZERO; // [비공개] 운영 값은 공개 저장소에서 제외

    private String key(UUID userId) {
      return RoomRedisKeys.joinAttempts(userId);
    }

    @Test
    @DisplayName("되돌림은 값이 있을 때만 하나 내리고 수명을 그대로 둔다")
    void releaseDecrementsKeepingTtl() {
      repository.reserveJoinAttempt(GUEST, null, 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외
      repository.reserveJoinAttempt(GUEST, null, 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외

      assertThat(repository.releaseJoinAttempt(GUEST, null)).isTrue();

      assertThat(redis.opsForValue().get(key(GUEST))).isEqualTo("1");
      assertThat(redis.getExpire(key(GUEST))).isPositive();
    }

    @Test
    @DisplayName("예약 뒤 창이 끝나 키가 사라지면 되돌림은 아무것도 만들지 않는다")
    void releaseAfterExpiryLeavesNoKey() {
      repository.reserveJoinAttempt(GUEST, null, 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외
      redis.delete(key(GUEST));

      assertThat(repository.releaseJoinAttempt(GUEST, null)).isFalse();

      assertThat(redis.hasKey(key(GUEST))).isFalse();
    }

    @Test
    @DisplayName("IP를 주면 사용자 키와 IP 키를 함께 올린다")
    void reserveCountsUserAndIp() {
      assertThat(repository.reserveJoinAttempt(GUEST, "203.0.113.7", 0, WINDOW)).isZero(); // [비공개] 운영 값은 공개 저장소에서 제외

      assertThat(redis.opsForValue().get(key(GUEST))).isEqualTo("1");
      assertThat(redis.opsForValue().get(RoomRedisKeys.joinAttemptsByIp("203.0.113.7")))
          .isEqualTo("1");
      assertThat(redis.getExpire(RoomRedisKeys.joinAttemptsByIp("203.0.113.7"))).isPositive();
    }

    @Test
    @DisplayName("IP를 준 되돌림은 두 키를 함께 내린다")
    void releaseDecrementsUserAndIp() {
      repository.reserveJoinAttempt(GUEST, "203.0.113.7", 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외

      assertThat(repository.releaseJoinAttempt(GUEST, "203.0.113.7")).isTrue();

      assertThat(redis.opsForValue().get(key(GUEST))).isEqualTo("0");
      assertThat(redis.opsForValue().get(RoomRedisKeys.joinAttemptsByIp("203.0.113.7")))
          .isEqualTo("0");
    }

    @Test
    @DisplayName("IP 지우기는 IP별 시도 횟수만 모두 지우고 사용자 키는 남긴다")
    void clearsIpAttemptsOnly() {
      repository.reserveJoinAttempt(GUEST, "203.0.113.7", 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외
      repository.reserveJoinAttempt(OTHER, "198.51.100.9", 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외

      repository.clearIpJoinAttempts();

      assertThat(redis.keys(RoomRedisKeys.joinAttemptsByIp("*"))).isEmpty();
      assertThat(redis.opsForValue().get(key(GUEST))).isEqualTo("1");
      assertThat(redis.opsForValue().get(key(OTHER))).isEqualTo("1");
    }

    @Test
    @DisplayName("지우기는 지정한 사용자의 시도 횟수만 지우고 다른 사용자의 횟수는 남긴다")
    void clearsOnlyGivenUsers() {
      repository.reserveJoinAttempt(GUEST, null, 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외
      repository.reserveJoinAttempt(OTHER, null, 0, WINDOW); // [비공개] 운영 값은 공개 저장소에서 제외

      repository.clearJoinAttempts(List.of(GUEST));

      assertThat(redis.hasKey(key(GUEST))).isFalse();
      assertThat(redis.opsForValue().get(key(OTHER))).isEqualTo("1");
    }
  }

  @Nested
  @DisplayName("종료")
  class End {

    @Test
    @DisplayName("방 키 넷·요약·필터 집합 여덟 개를 지우고 방 수가 0인 작품을 집계에서 지운다")
    void removesEverything() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(repository.end(ROOM, TITLE, RoomVisibility.PUBLIC)).isTrue();

      assertThat(
              redis.countExistingKeys(
                  List.of(
                      RoomRedisKeys.info(ROOM),
                      RoomRedisKeys.members(ROOM),
                      RoomRedisKeys.kicked(ROOM),
                      RoomRedisKeys.joinOrder(ROOM))))
          .isZero();
      assertThat(redis.opsForHash().hasKey(RoomRedisKeys.SUMMARY, ROOM)).isFalse();
      for (String scope : RoomRedisKeys.scopes(TITLE, RoomVisibility.PUBLIC)) {
        assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(scope), ROOM)).isNull();
        assertThat(redis.opsForZSet().score(RoomRedisKeys.created(scope), ROOM)).isNull();
      }
      assertThat(redis.opsForHash().hasKey(RoomRedisKeys.ANIME_COUNT, "17")).isFalse();
      assertThat(redis.opsForHash().hasKey(RoomRedisKeys.ANIME_TITLE, "17")).isFalse();
    }

    @Test
    @DisplayName("다시 불러도 ABSENT이고 작품 집계를 한 번 더 내리지 않는다")
    void idempotent() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.create(state(ROOM_2, RoomVisibility.PUBLIC), summary(ROOM_2), null);
      repository.end(ROOM, TITLE, RoomVisibility.PUBLIC);

      assertThat(repository.end(ROOM, TITLE, RoomVisibility.PUBLIC)).isFalse();

      assertThat(redis.opsForHash().get(RoomRedisKeys.ANIME_COUNT, "17")).isEqualTo("1");
    }
  }

  @Nested
  @DisplayName("시청자 수")
  class Viewers {

    @Test
    @DisplayName("네 시청자 점수 집합만 고치고 생성 집합은 그대로 둔다")
    void updatesViewerSets() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);

      assertThat(repository.updateViewers(ROOM, TITLE, RoomVisibility.PUBLIC, 3)).isTrue();

      for (String scope : RoomRedisKeys.scopes(TITLE, RoomVisibility.PUBLIC)) {
        assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(scope), ROOM))
            .isEqualTo(3 * 10_000_000d + 1);
        assertThat(redis.opsForZSet().score(RoomRedisKeys.created(scope), ROOM))
            .isEqualTo(CREATED_AT_MS * 1000d + 1);
      }
    }

    @Test
    @DisplayName("방 상태가 없으면 아무것도 쓰지 않고 끝난 방을 집합에 되살리지 않는다")
    void doesNotResurrect() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.end(ROOM, TITLE, RoomVisibility.PUBLIC);

      assertThat(repository.updateViewers(ROOM, TITLE, RoomVisibility.PUBLIC, 2)).isFalse();

      assertThat(redis.opsForZSet().score(RoomRedisKeys.viewers(RoomRedisKeys.ALL), ROOM)).isNull();
    }
  }

  @Nested
  @DisplayName("방장 교체")
  class ChangeHost {

    @Test
    @DisplayName("방 상태가 없으면 ABSENT다")
    void absent() {
      assertThat(repository.changeHost(ROOM, GUEST, 1).outcome())
          .isEqualTo(HostScriptResult.Outcome.ABSENT);
    }

    @Test
    @DisplayName("대상이 참여자가 아니거나 강퇴됐으면 NOT_MEMBER다")
    void notMember() {
      repository.restore(
          state(ROOM, RoomVisibility.PUBLIC),
          summary(ROOM),
          List.of(HOST),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS),
          null);

      assertThat(repository.changeHost(ROOM, OTHER, 1).outcome())
          .isEqualTo(HostScriptResult.Outcome.NOT_MEMBER);
      assertThat(repository.changeHost(ROOM, KICKED, 1).outcome())
          .isEqualTo(HostScriptResult.Outcome.NOT_MEMBER);
    }

    @Test
    @DisplayName("입력 버전이 더 크면 방장·버전을 바꾸고 CHANGED와 새 값을 돌려준다")
    void changes() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.join(ROOM, GUEST, CREATED_AT_MS + 1, true);

      HostScriptResult result = repository.changeHost(ROOM, GUEST, 1);

      assertThat(result)
          .isEqualTo(new HostScriptResult(HostScriptResult.Outcome.CHANGED, GUEST, 1));
      assertThat(repository.findState(ROOM).orElseThrow())
          .extracting(RoomState::hostId, RoomState::hostVersion)
          .containsExactly(GUEST, 1L);
    }

    @Test
    @DisplayName("같은 (방장, 버전)을 다시 보내면 SAME이고 Redis 값은 그대로다")
    void sameVersionIsSame() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.join(ROOM, GUEST, CREATED_AT_MS + 1, true);
      repository.changeHost(ROOM, GUEST, 1);

      HostScriptResult again = repository.changeHost(ROOM, GUEST, 1);

      assertThat(again).isEqualTo(new HostScriptResult(HostScriptResult.Outcome.SAME, GUEST, 1));
      assertThat(repository.findState(ROOM).orElseThrow())
          .extracting(RoomState::hostId, RoomState::hostVersion)
          .containsExactly(GUEST, 1L);
    }

    @Test
    @DisplayName("지금 버전이 입력 이상이면 바꾸지 않고 SAME과 지금 값을 돌려준다")
    void keepsNewer() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.join(ROOM, GUEST, CREATED_AT_MS + 1, true);
      repository.join(ROOM, OTHER, CREATED_AT_MS + 2, true);
      repository.changeHost(ROOM, GUEST, 2);

      HostScriptResult result = repository.changeHost(ROOM, OTHER, 1);

      assertThat(result).isEqualTo(new HostScriptResult(HostScriptResult.Outcome.SAME, GUEST, 2));
    }
  }

  @Nested
  @DisplayName("내 참여 방")
  class Participations {

    @Test
    @DisplayName("열린 방 중 참여한 방만 첫 입장 시각과 함께 돌려준다")
    void findsJoinedRoomsOnly() {
      repository.create(state(ROOM, RoomVisibility.PUBLIC), summary(ROOM), null);
      repository.create(state(ROOM_2, RoomVisibility.PUBLIC), summary(ROOM_2), null);
      repository.join(ROOM, GUEST, CREATED_AT_MS + 7, true);

      assertThat(repository.participations(GUEST))
          .containsExactly(Map.entry(ROOM, CREATED_AT_MS + 7));
      assertThat(repository.participations(HOST))
          .containsOnlyKeys(ROOM, ROOM_2)
          .containsEntry(ROOM, CREATED_AT_MS);
      assertThat(repository.participations(OTHER)).isEmpty();
    }
  }

  @Nested
  @DisplayName("생성 잠금")
  class Lock {

    @Test
    @DisplayName("같은 토큰이면 풀고 다른 토큰이면 두고 간다")
    void releasesOnlyOwnToken() {
      assertThat(repository.tryCreateLock(HOST, "mine", Duration.ofSeconds(10))).isTrue();
      assertThat(repository.tryCreateLock(HOST, "other", Duration.ofSeconds(10))).isFalse();

      repository.releaseCreateLock(HOST, "other");
      assertThat(redis.opsForValue().get(RoomRedisKeys.createLock(HOST))).isEqualTo("mine");

      repository.releaseCreateLock(HOST, "mine");
      assertThat(redis.hasKey(RoomRedisKeys.createLock(HOST))).isFalse();
    }
  }

  @Nested
  @DisplayName("감사 일괄 조회")
  class Audit {

    @Test
    @DisplayName("방 상태와 강퇴자·비참여자를 한 번에 돌려준다")
    void auditsMembership() {
      repository.restore(
          state(ROOM, RoomVisibility.PUBLIC),
          summary(ROOM),
          List.of(HOST),
          List.of(KICKED),
          Map.of(HOST, CREATED_AT_MS),
          null);

      RoomAuditResult result = repository.audit(ROOM, Set.of(HOST, KICKED, OTHER));

      assertThat(result)
          .isEqualTo(new RoomAuditResult(RoomAuditStatus.LIVE, Set.of(KICKED), Set.of(OTHER)));
    }

    @Test
    @DisplayName("방 상태가 없으면 ABSENT와 빈 목록이고 아무것도 쓰지 않는다")
    void absent() {
      RoomAuditResult result = repository.audit(ROOM, Set.of(HOST));

      assertThat(result).isEqualTo(new RoomAuditResult(RoomAuditStatus.ABSENT, Set.of(), Set.of()));
      assertThat(redis.hasKey(RoomRedisKeys.info(ROOM))).isFalse();
    }
  }

  private static RoomState state(String roomId, RoomVisibility visibility) {
    return new RoomState(
        roomId,
        RoomStatus.LIVE,
        visibility,
        "3기 정주행",
        TITLE,
        4127,
        4138,
        HOST,
        0,
        CREATED_AT_MS,
        0);
  }

  private static RoomSummary summary(String roomId) {
    EpisodeRef start = new EpisodeRef(4127, 2, 1);
    return new RoomSummary(
        roomId,
        "3기 정주행",
        RoomVisibility.PUBLIC,
        new RoomSummary.Anime(
            TITLE, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), "cover.jpg", "banner.jpg"),
        new EpisodeRange(start, new EpisodeRef(4138, 2, 12)),
        start,
        HOST,
        Instant.ofEpochMilli(CREATED_AT_MS),
        false);
  }

  private static JsonNode summaryOf(String roomId) {
    Object value = redis.opsForHash().get(RoomRedisKeys.SUMMARY, roomId);
    return JsonMapper.builder().build().readTree(value.toString());
  }
}
