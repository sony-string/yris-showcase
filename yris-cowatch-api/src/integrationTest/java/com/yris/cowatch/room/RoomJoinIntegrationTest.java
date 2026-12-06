package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRepository;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 공개방 입장. 이용 사건의 출처 판정(web)을 보려고 CORS 목록을 운영 웹 주소로 둔다 — 이 클래스의 요청은 그 밖에 Origin을 싣지 않는다. */
@TestPropertySource(properties = "yris.cors.allowed-origins=https://yris.live")
class RoomJoinIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean RoomRepository rooms;
  @Autowired RoomLifecycle lifecycle;

  @Nested
  @DisplayName("공개방 입장")
  class Joins {

    @Test
    @DisplayName("새 참여자는 참여자·입장 순서에 들어가고 사건 한 번 뒤 참여 행이 생긴다")
    void joinsPublicRoom() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);

      MvcTestResult result = join(U2, roomId);

      assertThat(result).hasStatusOk();
      assertThat(json(result).get("me").get("isHost").asBoolean()).isFalse();
      assertThat(redis.opsForSet().isMember(members(roomId), U2.toString())).isTrue();
      assertThat(redis.opsForZSet().score(joinOrder(roomId), U2.toString())).isNotNull();
      assertThat(events.of(RoomJoined.class)).hasSize(1);
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(participationRows(roomId, U2)).isEqualTo(1));
    }

    @Test
    @DisplayName("이미 참여자면 그대로 통과하고 사건을 내지 않으며 첫 입장 시각을 덮지 않는다")
    void rejoinIsIdempotent() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);
      join(U2, roomId);
      Double firstJoin = redis.opsForZSet().score(joinOrder(roomId), U2.toString());
      events.clear();

      assertThat(join(U2, roomId)).hasStatusOk();

      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(redis.opsForZSet().score(joinOrder(roomId), U2.toString())).isEqualTo(firstJoin);
    }

    @Test
    @DisplayName("같은 사용자의 입장 두 건이 함께 입장 스크립트 앞에 닿아도 둘 다 200이고 사건·참여 행은 하나다")
    void concurrentJoinsYieldOneRecord() throws Exception {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);
      // 두 요청이 모두 방 조회를 마치고 입장 스크립트 앞에 닿을 때까지 붙잡았다가 한꺼번에 놓는다.
      CountDownLatch bothArrived = new CountDownLatch(2);
      doAnswer(
              invocation -> {
                bothArrived.countDown();
                assertThat(bothArrived.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .join(eq(roomId), eq(U2), anyLong(), eq(true));
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        Callable<Integer> attempt = () -> join(U2, roomId).getResponse().getStatus();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : pool.invokeAll(List.of(attempt, attempt))) {
          statuses.add(future.get());
        }

        assertThat(statuses).containsExactly(200, 200);
        assertThat(events.of(RoomJoined.class)).hasSize(1);
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(participationRows(roomId, U2)).isEqualTo(1));
      } finally {
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("공개방 입장에 실려 온 입장 코드는 보지 않는다")
    void ignoresJoinCodeOnPublicRoom() {
      MvcTestResult result =
          mvc.post()
              .uri("/v1/rooms/{roomId}/join", R1)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U5))
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"joinCode\": \"whatever\"}")
              .exchange();

      assertThat(result).hasStatusOk();
    }
  }

  /**
   * 입장 지표의 봇이 연 방 태그 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다. 「10의 방」은 시스템
   * 토큰으로, 「11의 방」은 회원 토큰으로 만든 공개방이다.
   */
  @Nested
  @DisplayName("봇이 연 방")
  class BotRooms {

    private double joins(String result, String botRoom) {
      return counter("yris.room.join", "result", result, "bot_room", botRoom);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 29 — 회원이 10의 방에 처음 들어오면 yris.room.join{result=NEW,bot_room=true}, 11의 방이면 false가"
            + " 1 오른다")
    void tagsFirstJoin() {
      String botRoom = createA1BotRoom(UUID.randomUUID());
      String memberRoom = createA1Room(U3);
      double botBefore = joins("NEW", "true");
      double memberBefore = joins("NEW", "false");

      assertThat(join(U2, botRoom)).hasStatusOk();
      assertThat(joins("NEW", "true")).isEqualTo(botBefore + 1);
      assertThat(joins("NEW", "false")).isEqualTo(memberBefore);

      assertThat(join(U2, memberRoom)).hasStatusOk();
      assertThat(joins("NEW", "false")).isEqualTo(memberBefore + 1);
      assertThat(joins("NEW", "true")).isEqualTo(botBefore + 1);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 30 — 10의 방에서 강퇴된 회원이 들어오면 403이고 yris.room.join{result=kicked,bot_room=true}가 1 오른다")
    void tagsKickedJoinOnBotRoom() {
      UUID bot = UUID.randomUUID();
      String botRoom = createA1BotRoom(bot);
      assertThat(join(U4, botRoom)).hasStatusOk();
      assertThat(
              mvc.post()
                  .uri("/v1/rooms/{roomId}/kick", botRoom)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.systemAccess(bot))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"userId\": \"" + U4 + "\"}")
                  .exchange())
          .hasStatusOk();
      double before = joins("kicked", "true");

      MvcTestResult result = join(U4, botRoom);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("kicked");
      assertThat(joins("kicked", "true")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 31 — 형식 틀린 방·없는 방·끝난 10의 방 입장은 404·404·409이고 셋 다 bot_room=false이며 입장 지표는 요약을"
            + " 읽지 않는다")
    void tagsUnknownRoomsWithoutSummaryRead() {
      String endedBotRoom = createA1BotRoom(UUID.randomUUID());
      lifecycle.end(endedBotRoom, "EMPTY_TIMEOUT");
      String missing = "r_ffffffffffff7fff8fffffffffffffff";
      double notFoundFalse = joins("room-not-found", "false");
      double endedFalse = joins("room-ended", "false");
      double notFoundTrue = joins("room-not-found", "true");
      double endedTrue = joins("room-ended", "true");
      clearInvocations(roomRedis);

      assertThat(join(U2, "r_XYZ")).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(join(U2, missing)).hasStatus(HttpStatus.NOT_FOUND);
      MvcTestResult ended = join(U2, endedBotRoom);
      assertThat(ended).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(ended)).isEqualTo("room-ended");

      assertThat(joins("room-not-found", "false")).isEqualTo(notFoundFalse + 2);
      assertThat(joins("room-ended", "false")).isEqualTo(endedFalse + 1);
      assertThat(joins("room-not-found", "true")).isEqualTo(notFoundTrue);
      assertThat(joins("room-ended", "true")).isEqualTo(endedTrue);
      verify(roomRedis, never()).findSummary(any());
    }
  }

  @Nested
  @DisplayName("거절")
  class Rejects {

    @Test
    @DisplayName("강퇴 set의 U4는 403 kicked이고 참여자 set은 그대로다")
    void rejectsKicked() {
      assertThat(get(U1, R1)).hasStatusOk();
      var before = redis.opsForSet().members(members(R1));

      MvcTestResult result = join(U4, R1);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("kicked");
      assertThat(redis.opsForSet().members(members(R1))).isEqualTo(before);
    }

    @Test
    @DisplayName("끝난 지 24시간 안의 방은 409 room-ended, 지나면 404 room-not-found다")
    void rejectsEndedRoom() {
      MvcTestResult withinDay = join(U2, R3);
      assertThat(withinDay).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(withinDay)).isEqualTo("room-ended");

      endedHoursAgo(R3, 25);
      MvcTestResult afterDay = join(U2, R3);
      assertThat(afterDay).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(afterDay)).isEqualTo("room-not-found");
    }

    @Test
    @DisplayName("형식은 맞지만 없는 방은 404 room-not-found다")
    void rejectsUnknownRoom() {
      MvcTestResult result = join(U2, "r_ffffffffffff7fff8fffffffffffffff");

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("room-not-found");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"abc", "r_XYZ"})
    @DisplayName("형식이 틀린 방 ID는 RDS를 보지 않고 404 room-not-found다")
    void rejectsMalformedIdWithoutDatabase(String roomId) {
      MvcTestResult result = join(U2, roomId);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("room-not-found");
      verify(rooms, never()).findByRoomUid(any());
    }

    @Test
    @DisplayName("입장 스크립트 직전에 방이 끝나면 409 room-ended이고 참여를 더하지 않는다")
    void endRacingJoinWins() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);
      doAnswer(
              invocation -> {
                lifecycle.end(roomId, "EMPTY_TIMEOUT");
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .join(eq(roomId), eq(U2), anyLong(), eq(true));

      MvcTestResult result = join(U2, roomId);

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-ended");
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(participationRows(roomId, U2)).isZero();
    }

    @Test
    @DisplayName("토큰 없는 입장·단건·내 참여 조회는 각각 401 unauthenticated다")
    void rejectsAnonymous() {
      for (MvcTestResult result :
          List.of(
              mvc.post().uri("/v1/rooms/{roomId}/join", R1).exchange(),
              mvc.get().uri("/v1/rooms/{roomId}", R1).exchange(),
              mvc.get().uri("/v1/participations").exchange())) {
        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(problemType(result)).isEqualTo("unauthenticated");
      }
    }
  }

  @Nested
  @DisplayName("Redis에서 빠진 방")
  class Restored {

    @Test
    @DisplayName("Redis를 비운 뒤에도 강퇴는 유지돼 U4는 403 kicked다")
    void keepsKickAfterRestore() {
      flushRedis();

      MvcTestResult result = join(U4, R1);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("kicked");
    }

    @Test
    @DisplayName("Redis를 비운 뒤 끝난 방에 입장하면 409 room-ended이고 Redis에 아무것도 쓰지 않는다")
    void doesNotRestoreEndedRoom() {
      flushRedis();

      MvcTestResult result = join(U2, R3);

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-ended");
      assertThat(redis.keys("cowatch:room:*")).isEmpty();
    }
  }

  @Nested
  @DisplayName("이용 사건")
  class UsageEvents {

    private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

    private Map<String, Object> onlyJoin(CapturedLogs logs) {
      List<Map<String, Object>> lines = usage(logs, "room_join");
      assertThat(lines).hasSize(1);
      return lines.getFirst();
    }

    @Test
    @DisplayName("첫 입장은 room_join outcome=new, 유효 번호·웹 Origin이 실리고 room.join 운영 로그에는 번호가 없다")
    void recordsNewJoin() {
      String roomId = createA1Room(U3);
      try (CapturedLogs logs = usageLogs();
          CapturedLogs decisions = CapturedLogs.of(RoomCommandService.class)) {
        assertThat(
                join(
                    U2,
                    roomId,
                    Map.of(
                        "X-Yris-Visitor-Id",
                        VISITOR.toString(),
                        HttpHeaders.ORIGIN,
                        "https://yris.live")))
            .hasStatusOk();

        assertThat(logs.events())
            .extracting(CapturedLogs.Event::message)
            .containsExactly("cowatch.room_join");
        assertThat(onlyJoin(logs))
            .containsEntry("outcome", "new")
            .containsEntry("visitor_id", VISITOR.toString())
            .containsEntry("visitor_source", "header")
            .containsEntry("logged_in", true)
            .containsEntry("client", "web");
        assertThat(decisions.fullTexts()).noneMatch(text -> text.contains(VISITOR.toString()));
      }
    }

    @Test
    @DisplayName("유효 번호에 X-Yris-No-Track: 1이면 outcome=new 그대로 번호 없이 opted_out")
    void recordsNoTrackJoin() {
      String roomId = createA1Room(U3);
      try (CapturedLogs logs = usageLogs()) {
        assertThat(
                join(
                    U2,
                    roomId,
                    Map.of("X-Yris-Visitor-Id", VISITOR.toString(), "X-Yris-No-Track", "1")))
            .hasStatusOk();

        assertThat(onlyJoin(logs))
            .containsEntry("outcome", "new")
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", "opted_out");
      }
    }

    @Test
    @DisplayName("이미 참여자의 재입장은 outcome=existing")
    void recordsRejoin() {
      String roomId = createA1Room(U3);
      join(U2, roomId);
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U2, roomId)).hasStatusOk();

        assertThat(onlyJoin(logs)).containsEntry("outcome", "existing");
      }
    }

    @Test
    @DisplayName("공개방 강퇴자는 403 outcome=kicked")
    void recordsKicked() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U4, R1)).hasStatus(HttpStatus.FORBIDDEN);

        assertThat(onlyJoin(logs)).containsEntry("outcome", "kicked");
      }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"abc", "r_ffffffffffff7fff8fffffffffffffff"})
    @DisplayName("형식 틀린 방·없는 방은 404 outcome=room_not_found")
    void recordsNotFound(String roomId) {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U2, roomId)).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(onlyJoin(logs)).containsEntry("outcome", "room_not_found");
      }
    }

    @Test
    @DisplayName("끝난 방은 409 outcome=room_ended")
    void recordsEnded() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U2, R3)).hasStatus(HttpStatus.CONFLICT);

        assertThat(onlyJoin(logs)).containsEntry("outcome", "room_ended");
      }
    }

    @Test
    @DisplayName(
        "입장 스크립트가 NEW를 낸 뒤 방 상태 조회가 비면 409 outcome=room_ended이고 room.join의 result는 NEW 그대로다")
    void recordsEndedAfterNew() {
      String roomId = createA1Room(U3);
      doReturn(Optional.empty()).when(roomRedis).findState(roomId);
      try (CapturedLogs logs = usageLogs();
          CapturedLogs decisions = CapturedLogs.of(RoomCommandService.class)) {
        MvcTestResult result = join(U2, roomId);

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(problemType(result)).isEqualTo("room-ended");
        assertThat(onlyJoin(logs)).containsEntry("outcome", "room_ended");
        assertThat(
                decisions.events().stream()
                    .filter(e -> e.message().equals("room.join"))
                    .map(e -> e.keyValues().get("result")))
            .containsExactly("NEW");
      }
    }

    @Test
    @DisplayName("입장 중 Redis 예외면 5xx 그대로 outcome=error")
    void recordsStorageFailure() {
      String roomId = createA1Room(U3);
      doThrow(new RedisSystemException("redis down", new RuntimeException()))
          .when(roomRedis)
          .join(eq(roomId), eq(U2), anyLong(), eq(true));
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U2, roomId).getResponse().getStatus()).isGreaterThanOrEqualTo(500);

        assertThat(onlyJoin(logs)).containsEntry("outcome", "error");
      }
    }

    @Test
    @DisplayName("깨진 JSON 본문은 400이고 서비스에 닿지 않아 사건 줄이 없다")
    void skipsUnparsableBody() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(
                mvc.post()
                    .uri("/v1/rooms/{roomId}/join", R1)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U5))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{not json")
                    .exchange())
            .hasStatus(HttpStatus.BAD_REQUEST);

        assertThat(logs.events()).isEmpty();
      }
    }
  }

  private long participationRows(String roomId, java.util.UUID user) {
    return jdbc.sql(
            "SELECT count(*) FROM room_participation p JOIN room r ON r.id = p.room_id"
                + " WHERE r.room_uid = :uid AND p.user_uid = :user")
        .param("uid", uidOf(roomId))
        .param("user", user)
        .query(Long.class)
        .single();
  }
}
