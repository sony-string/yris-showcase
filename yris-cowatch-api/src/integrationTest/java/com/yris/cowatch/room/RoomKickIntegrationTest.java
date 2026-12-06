package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.cowatch.common.config.EventConfig;
import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 방장 강퇴 — 대체 구현의 고정 방 R1(방장 U1, 참여 U2·U3, U4 강퇴)·R3(끝난 방) 위에서 본다.
 *
 * <p>세션 회수 포트는 실제 빈을 스파이로 감싸 호출만 센다(대체 구현의 임시 연결 동작은 그대로다). 스크립트 실패는 Redis 저장소 스파이에 주입한다.
 */
class RoomKickIntegrationTest extends RoomIntegrationTestSupport {

  private static final String UNKNOWN = "r_ffffffffffff7fff8fffffffffffffff";

  @MockitoSpyBean SessionControl sessions;
  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean RoomEventBus roomEvents;
  @MockitoSpyBean RoomRowRepository rows;
  @Autowired RoomLifecycle lifecycle;
  @Autowired RoomAccess access;

  /** R1을 Redis에 되살려 둔다 — 대부분의 경우가 열린 방의 Redis 상태에서 시작한다. */
  @BeforeEach
  void restoreR1() {
    assertThat(get(U1, R1)).hasStatusOk();
    events.clear();
    clearInvocations(sessions, roomRedis, roomEvents, rows);
  }

  MvcTestResult kick(UUID requester, String roomId, UUID target) {
    return kickWithBody(requester, roomId, "{\"userId\": \"" + target + "\"}");
  }

  MvcTestResult kickWithBody(UUID requester, String roomId, String body) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/kick", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(requester))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** 방 키 셋의 지금 값 — 거절이 아무것도 바꾸지 않았는지 보는 데 쓴다. */
  Map<String, Object> roomKeys(String roomId) {
    return Map.of(
        "info", redis.opsForHash().entries(info(roomId)),
        "members", redis.opsForSet().members(members(roomId)),
        "kicked", redis.opsForSet().members(kicked(roomId)),
        "joinOrder", redis.opsForZSet().rangeWithScores(joinOrder(roomId), 0, -1));
  }

  /** 세션 회수가 불리지 않았다 — 방 종료 알림이 임시 연결을 닫는 호출은 회수가 아니라 세지 않는다. */
  void assertNoRevoke() {
    verify(sessions, never()).revoke(any(), any());
  }

  /** 방송 본문의 userId가 그 사용자인지. */
  static Object payloadWithUser(UUID user) {
    return argThat(
        payload ->
            JSON.valueToTree(payload)
                .equals(JSON.createObjectNode().put("userId", user.toString())));
  }

  Map<String, Object> participation(UUID user) {
    return jdbc
        .sql(
            "SELECT p.joined_at, p.kicked_at, p.kicked_by FROM room_participation p"
                + " JOIN room r ON r.id = p.room_id WHERE r.room_uid = :uid AND p.user_uid = :u")
        .param("uid", uidOf(R1))
        .param("u", user)
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(Map.of());
  }

  /** 강퇴 기록이 RDS에 반영될 때까지 기다린다 — 기록은 사건을 받은 기록 경로가 비동기로 쓴다. */
  Map<String, Object> awaitKickRecorded(UUID user) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(participation(user).get("kicked_at")).isNotNull());
    return participation(user);
  }

  @Nested
  @DisplayName("강퇴")
  class Kicks {

    @Test
    @DisplayName("방장 U1이 U2를 강퇴하면 200 빈 바디이고 U2가 참여자·입장 순서에서 빠져 강퇴 set에 들며 방장 버전은 그대로다")
    void kicksMember() {
      Object hostVersion = redis.opsForHash().get(info(R1), "hostVersion");

      MvcTestResult result = kick(U1, R1, U2);

      assertThat(result).hasStatusOk();
      assertThat(result.getResponse().getContentLength()).isZero();
      assertThat(redis.opsForSet().isMember(members(R1), U2.toString())).isFalse();
      assertThat(redis.opsForZSet().score(joinOrder(R1), U2.toString())).isNull();
      assertThat(redis.opsForSet().isMember(kicked(R1), U2.toString())).isTrue();
      assertThat(redis.opsForHash().get(info(R1), "hostVersion")).isEqualTo(hostVersion);
      assertThat(events.of(MemberKicked.class))
          .singleElement()
          .satisfies(
              kicked -> {
                assertThat(kicked.roomId()).isEqualTo(R1);
                assertThat(kicked.userId()).isEqualTo(U2);
                assertThat(kicked.kickedBy()).isEqualTo(U1);
              });
      verify(sessions, times(1)).revoke(R1, U2);
      verify(roomEvents, times(1))
          .publish(eq(R1), eq("room"), eq("room.member-kicked"), payloadWithUser(U2));
      Map<String, Object> row = awaitKickRecorded(U2);
      assertThat(((Timestamp) row.get("kicked_at")).toInstant())
          .isEqualTo(events.of(MemberKicked.class).getFirst().at());
      assertThat(row.get("kicked_by")).isEqualTo(U1);
    }

    @Test
    @DisplayName("스크립트 → MemberKicked → 회수 → 응답 순서다")
    void runsInOrder() {
      List<String> calls = new ArrayList<>();
      doAnswer(
              invocation -> {
                calls.add("script");
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .kick(any(), any(), any());
      doAnswer(
              invocation -> {
                calls.add("revoke after " + events.of(MemberKicked.class).size() + " event");
                return invocation.callRealMethod();
              })
          .when(sessions)
          .revoke(any(), any());

      MvcTestResult result = kick(U1, R1, U2);
      calls.add("response " + result.getResponse().getStatus());

      assertThat(calls).containsExactly("script", "revoke after 1 event", "response 200");
    }

    @Test
    @DisplayName("강퇴된 U2가 다시 입장하면 403 kicked다")
    void kickedCannotRejoin() {
      kick(U1, R1, U2);

      MvcTestResult result = join(U2, R1);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("kicked");
    }

    @Test
    @DisplayName("이미 강퇴된 U4는 200이고 회수만 한 번 다시 부르며 사건이 없고 참여 행의 강퇴 칸은 그대로다")
    void alreadyKicked() {
      Map<String, Object> before = participation(U4);

      assertThat(kick(U1, R1, U4)).hasStatusOk();

      verify(sessions, times(1)).revoke(R1, U4);
      assertThat(events.of(MemberKicked.class)).isEmpty();
      assertThat(participation(U4))
          .containsEntry("kicked_at", before.get("kicked_at"))
          .containsEntry("kicked_by", before.get("kicked_by"));
      assertThat(before.get("kicked_at")).isNotNull();
    }

    @Test
    @DisplayName("접속이 없는 참여자 U3도 200이고 회수를 한 번 부른다")
    void kicksOfflineMember() {
      assertThat(kick(U1, R1, U3)).hasStatusOk();

      verify(sessions, times(1)).revoke(R1, U3);
    }
  }

  @Nested
  @DisplayName("거절")
  class Rejects {

    @Test
    @DisplayName(
        "비방장 요청 7조합(요청자 U2·U4·U5 × 대상 U3·U4·U5, 자기 지정 제외)은 모두 같은 본문의 403 not-host이고 아무것도 바꾸지 않는다")
    void rejectsNonHost() throws Exception {
      Map<String, Object> before = roomKeys(R1);
      List<String> bodies = new ArrayList<>();

      for (UUID requester : List.of(U2, U4, U5)) {
        for (UUID target : List.of(U3, U4, U5)) {
          if (requester.equals(target)) {
            continue;
          }
          MvcTestResult result = kick(requester, R1, target);
          assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
          bodies.add(result.getResponse().getContentAsString());
        }
      }

      assertThat(bodies).hasSize(7).allSatisfy(body -> assertThat(body).isEqualTo(bodies.get(0)));
      assertThat(JSON.readTree(bodies.get(0)).get("type").asString()).isEqualTo("not-host");
      assertThat(roomKeys(R1)).isEqualTo(before);
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    static Stream<Arguments> selfKicks() {
      return Stream.of(
          Arguments.of("방장", U1, R1),
          Arguments.of("비방장", U2, R1),
          Arguments.of("끝난 방", U1, R3),
          Arguments.of("없는 방", U1, UNKNOWN));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("selfKicks")
    @DisplayName("자기 지정은 방장·비방장·끝난 방·없는 방 모두 422 cannot-kick-self이고 Redis·RDS를 보지 않는다")
    void rejectsSelf(String label, UUID requester, String roomId) throws Exception {
      double restoredBefore = counter("yris.room.restored", "trigger", "kick");
      clearInvocations(roomRedis);

      MvcTestResult result = kick(requester, roomId, requester);

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      JsonNode problem = json(result);
      assertThat(problem.get("type").asString()).isEqualTo("cannot-kick-self");
      assertThat(problem.get("title").asString()).isEqualTo("자기 자신은 강퇴할 수 없습니다");
      assertThat(result.getResponse().getContentAsString()).doesNotContain(requester.toString());
      verifyNoInteractions(roomRedis);
      assertNoRevoke();
      assertThat(counter("yris.room.restored", "trigger", "kick")).isEqualTo(restoredBefore);
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @Test
    @DisplayName("한 번도 입장하지 않은 U5를 강퇴하면 403 not-a-member이고 강퇴 set은 그대로다")
    void rejectsOutsider() {
      Map<String, Object> before = roomKeys(R1);

      MvcTestResult result = kick(U1, R1, U5);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("not-a-member");
      assertThat(roomKeys(R1)).isEqualTo(before);
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @Test
    @DisplayName("끝난 지 24시간 안의 방은 409 room-ended다")
    void rejectsEndedWithinRetention() {
      MvcTestResult result = kick(U1, R3, U2);

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-ended");
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @Test
    @DisplayName("끝난 지 25시간 된 방은 404 room-not-found다")
    void rejectsEndedAfterRetention() {
      endedHoursAgo(R3, 25);

      MvcTestResult result = kick(U1, R3, U2);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("room-not-found");
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @Test
    @DisplayName("없는 방은 404 room-not-found다")
    void rejectsUnknownRoom() {
      MvcTestResult result = kick(U1, UNKNOWN, U2);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("room-not-found");
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"abc", "r_XYZ"})
    @DisplayName("형식이 틀린 방 ID는 Redis를 보지 않고 404 room-not-found다")
    void rejectsMalformedIdWithoutRedis(String malformed) {
      clearInvocations(roomRedis);

      MvcTestResult result = kick(U1, malformed, U2);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("room-not-found");
      verifyNoInteractions(roomRedis);
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{}", "{\"userId\": \"U2\"}", "{not json"})
    @DisplayName("대상 누락·UUID 아님·잘못된 JSON은 400 invalid-request다")
    void rejectsMalformedBody(String body) {
      MvcTestResult result = kickWithBody(U1, R1, body);

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      verifyNoInteractions(roomRedis);
      assertNoRevoke();
    }

    @Test
    @DisplayName("토큰이 없으면 401 unauthenticated다")
    void rejectsAnonymous() {
      MvcTestResult result =
          mvc.post()
              .uri("/v1/rooms/{roomId}/kick", R1)
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"userId\": \"" + U2 + "\"}")
              .exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(problemType(result)).isEqualTo("unauthenticated");
      verifyNoInteractions(roomRedis);
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }
  }

  @Nested
  @DisplayName("복구·방장 교체와의 관계")
  class WithRestoreAndHost {

    @Test
    @DisplayName("Redis를 비운 뒤 강퇴하면 되살린 뒤 200이고, 강퇴 set에 U4와 U3가, 입장 순서에는 둘 다 없다")
    void kicksAfterRestore() {
      double restoredBefore = counter("yris.room.restored", "trigger", "kick");
      flushRedis();

      assertThat(kick(U1, R1, U3)).hasStatusOk();

      assertThat(redis.opsForSet().members(kicked(R1)))
          .containsExactlyInAnyOrder(U4.toString(), U3.toString());
      assertThat(redis.opsForZSet().range(joinOrder(R1), 0, -1))
          .containsExactlyInAnyOrder(U1.toString(), U2.toString());
      assertThat(counter("yris.room.restored", "trigger", "kick")).isEqualTo(restoredBefore + 1);
    }

    @Test
    @DisplayName("방장 교체 뒤 옛 방장 U1의 강퇴는 403 not-host다")
    void formerHostCannotKick() {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      MvcTestResult result = kick(U1, R1, U3);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("not-host");
    }

    @Test
    @DisplayName("강퇴된 U2로 방장을 바꾸면 not-a-member다")
    void cannotHandOverToKicked() {
      kick(U1, R1, U2);

      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.NOT_A_MEMBER));
    }
  }

  @Nested
  @DisplayName("강퇴 뒤 조회·권한")
  class AfterKick {

    @Test
    @DisplayName("U2의 내 참여 방에 R1이 없고, U2의 R1 단건은 비참여자 스냅샷(me·subscribe null)이다")
    void queriesAsOutsider() {
      kick(U1, R1, U2);

      assertThat(json(participations(U2)).get("items"))
          .extracting(item -> item.get("roomId").asString())
          .doesNotContain(R1);
      JsonNode room = json(get(U2, R1));
      assertThat(room.get("me").isNull()).isTrue();
      assertThat(room.get("subscribe").isNull()).isTrue();
    }

    @Test
    @DisplayName("R1에서 U2는 isMember false이고 requireMember는 kicked다")
    void accessDeniesKicked() {
      kick(U1, R1, U2);

      assertThat(access.isMember(R1, U2)).isFalse();
      assertThatThrownBy(() -> access.requireMember(R1, U2))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.KICKED));
    }
  }

  @Nested
  @DisplayName("기록·방송")
  class RecordAndBroadcast {

    @Test
    @DisplayName(
        "강퇴 기록이 반영된 뒤 Redis를 비우고 U2가 입장하면, 되살린 강퇴 set에 U2가 있고 입장 순서에 U2·U4가 없으며 403 kicked다")
    void restoresKickFromRecord() {
      kick(U1, R1, U2);
      awaitKickRecorded(U2);
      flushRedis();

      MvcTestResult result = join(U2, R1);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("kicked");
      assertThat(redis.opsForSet().members(kicked(R1))).contains(U2.toString(), U4.toString());
      assertThat(redis.opsForZSet().range(joinOrder(R1), 0, -1))
          .doesNotContain(U2.toString(), U4.toString());
    }

    @Test
    @DisplayName("방송이 예외를 던져도 강퇴는 200이고 기록은 반영되며 회수는 한 번, ERROR 로그가 남는다")
    void isolatesBroadcastFailure() {
      doThrow(new IllegalStateException("broker boom"))
          .when(roomEvents)
          .publish(eq(R1), eq("room"), eq("room.member-kicked"), any());

      try (CapturedLogs logs = CapturedLogs.of(EventConfig.class)) {
        assertThat(kick(U1, R1, U2)).hasStatusOk();

        assertThat(logs.errors()).anyMatch(line -> line.contains("event listener failed"));
      }
      verify(sessions, times(1)).revoke(R1, U2);
      assertThat(awaitKickRecorded(U2)).containsEntry("kicked_by", U1);
    }

    @Test
    @DisplayName("강퇴 뒤 SQL로 방·대상·실행자·시각을 조회할 수 있다")
    void leavesReportTrail() {
      kick(U1, R1, U2);
      awaitKickRecorded(U2);

      Map<String, Object> trail =
          jdbc.sql(
                  "SELECT r.room_uid, p.user_uid, p.kicked_by, p.kicked_at"
                      + " FROM room_participation p JOIN room r ON r.id = p.room_id"
                      + " WHERE p.kicked_at IS NOT NULL AND p.user_uid = :u")
              .param("u", U2)
              .query()
              .singleRow();

      assertThat(trail)
          .containsEntry("room_uid", uidOf(R1))
          .containsEntry("user_uid", U2)
          .containsEntry("kicked_by", U1);
      assertThat(trail.get("kicked_at")).isNotNull();
    }
  }

  @Nested
  @DisplayName("경합")
  class Races {

    @Test
    @DisplayName(
        "참여자 U3의 재입장과 U3 강퇴가 함께 스크립트 앞에 닿아도 강퇴는 200, 입장은 200 또는 403 kicked이고 끝에는 강퇴 set에만 있다")
    void kickRacingRejoin() throws Exception {
      CountDownLatch bothArrived = new CountDownLatch(2);
      doAnswer(
              invocation -> {
                bothArrived.countDown();
                assertThat(bothArrived.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .join(eq(R1), eq(U3), anyLong(), eq(true));
      doAnswer(
              invocation -> {
                bothArrived.countDown();
                assertThat(bothArrived.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .kick(R1, U1, U3);
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        Future<MvcTestResult> joining = pool.submit(() -> join(U3, R1));
        Future<MvcTestResult> kicking = pool.submit(() -> kick(U1, R1, U3));

        assertThat(kicking.get(10, TimeUnit.SECONDS)).hasStatusOk();
        assertThat(joining.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isIn(200, 403);
      } finally {
        pool.shutdownNow();
      }

      assertThat(redis.opsForSet().isMember(kicked(R1), U3.toString())).isTrue();
      assertThat(redis.opsForSet().isMember(members(R1), U3.toString())).isFalse();
      assertThat(redis.opsForZSet().score(joinOrder(R1), U3.toString())).isNull();
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(awaitKickRecorded(U3)).containsEntry("kicked_by", U1);
    }

    @Test
    @DisplayName("강퇴 스크립트 뒤 사건 전에 방이 끝나도 200이고 방 키는 되살아나지 않으며 기록은 남고 회수는 한 번이다")
    void endRacingKickEvent() {
      doAnswer(
              invocation -> {
                Object outcome = invocation.callRealMethod();
                lifecycle.end(R1, "EMPTY_TIMEOUT");
                return outcome;
              })
          .when(roomRedis)
          .kick(R1, U1, U2);

      assertThat(kick(U1, R1, U2)).hasStatusOk();

      assertThat(redis.countExistingKeys(List.of(info(R1), members(R1), kicked(R1), joinOrder(R1))))
          .isZero();
      assertThat(awaitKickRecorded(U2)).containsEntry("kicked_by", U1);
      verify(sessions, times(1)).revoke(R1, U2);
    }

    @Test
    @DisplayName("방이 끝난 뒤의 강퇴는 409 room-ended이고 회수가 없다")
    void kickAfterEnd() {
      lifecycle.end(R1, "EMPTY_TIMEOUT");

      MvcTestResult result = kick(U1, R1, U2);

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-ended");
      assertNoRevoke();
    }

    @Test
    @DisplayName(
        "방장 교체의 RDS 커밋 뒤 교체 스크립트 전에 U1이 U2를 강퇴하면 강퇴는 200, 교체는 not-a-member이고 Redis 방장·버전은 U1·0 그대로다")
    void kickRacingHandover() {
      List<MvcTestResult> kicks = new ArrayList<>();
      doAnswer(
              invocation -> {
                Object committed = invocation.callRealMethod();
                if (kicks.isEmpty()) {
                  kicks.add(kick(U1, R1, U2));
                }
                return committed;
              })
          .when(rows)
          .changeHostIfExpected(any(), eq(U2), eq(0L), any());

      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.NOT_A_MEMBER));

      assertThat(kicks).singleElement().satisfies(result -> assertThat(result).hasStatusOk());
      assertThat(redis.opsForHash().get(info(R1), "hostId")).isEqualTo(U1.toString());
      assertThat(redis.opsForHash().get(info(R1), "hostVersion")).isEqualTo("0");
      assertThat(events.of(HostChanged.class)).isEmpty();
      assertThat(awaitKickRecorded(U2)).containsEntry("kicked_by", U1);
    }
  }

  @Nested
  @DisplayName("회수 실패")
  class RevokeFailure {

    @Test
    @DisplayName("회수가 실패하면 500이고 강퇴·사건·기록은 남으며, 다시 보내면 회수만 해 200, 재회수도 실패하면 사건 없이 500이다")
    void keepsKickWhenRevokeFails() {
      double revokeFailedBefore = counter("yris.room.kick.revoke.failed");
      doThrow(new IllegalStateException("broker down")).when(sessions).revoke(R1, U2);

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        MvcTestResult failed = kick(U1, R1, U2);

        assertThat(failed).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(logs.events())
            .extracting(CapturedLogs.Event::level, CapturedLogs.Event::message)
            .containsExactly(tuple("INFO", "room.kick"), tuple("ERROR", "room.kick.revoke-failed"));
        assertThat(logs.events().getFirst().keyValues()).containsEntry("result", "kicked");
      }
      assertThat(redis.opsForSet().isMember(kicked(R1), U2.toString())).isTrue();
      assertThat(events.of(MemberKicked.class)).hasSize(1);
      assertThat(awaitKickRecorded(U2)).containsEntry("kicked_by", U1);
      assertThat(counter("yris.room.kick.revoke.failed")).isEqualTo(revokeFailedBefore + 1);

      doCallRealMethod().when(sessions).revoke(R1, U2);
      clearInvocations(sessions);
      assertThat(kick(U1, R1, U2)).hasStatusOk();
      verify(sessions, times(1)).revoke(R1, U2);
      assertThat(events.of(MemberKicked.class)).hasSize(1);

      doThrow(new IllegalStateException("broker down again")).when(sessions).revoke(R1, U2);
      assertThat(kick(U1, R1, U2)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
      assertThat(events.of(MemberKicked.class)).hasSize(1);
    }
  }

  @Nested
  @DisplayName("로그·지표")
  class Observability {

    @Test
    @DisplayName(
        "강퇴·이미 강퇴·비방장·자기 지정·비참여 대상·끝난 방마다 room.kick 한 줄(방·요청자·대상·결과)이고, 지표 태그는 result뿐이며 토큰 값은 없다")
    void logsOneLinePerDecision() {
      String token = TestTokens.access(U1);
      List<String[]> expected = new ArrayList<>();

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        kick(U1, R1, U2);
        expected.add(new String[] {R1, U1.toString(), U2.toString(), "kicked"});
        kick(U1, R1, U4);
        expected.add(new String[] {R1, U1.toString(), U4.toString(), "already_kicked"});
        kick(U3, R1, U4);
        expected.add(new String[] {R1, U3.toString(), U4.toString(), "not_host"});
        kick(U1, R1, U1);
        expected.add(new String[] {R1, U1.toString(), U1.toString(), "self"});
        kick(U1, R1, U5);
        expected.add(new String[] {R1, U1.toString(), U5.toString(), "not_member"});
        kick(U1, R3, U3);
        expected.add(new String[] {R3, U1.toString(), U3.toString(), "ended"});
        kick(U1, UNKNOWN, U3);
        expected.add(new String[] {UNKNOWN, U1.toString(), U3.toString(), "not_found"});
        kick(U1, "abc", U3);
        expected.add(new String[] {"abc", U1.toString(), U3.toString(), "not_found"});

        assertThat(logs.events()).hasSize(expected.size());
        for (int i = 0; i < expected.size(); i++) {
          CapturedLogs.Event event = logs.events().get(i);
          assertThat(event.level()).isEqualTo("INFO");
          assertThat(event.message()).isEqualTo("room.kick");
          assertThat(event.keyValues()).containsOnlyKeys("roomId", "userId", "targetId", "result");
          assertThat(event.keyValues().values())
              .extracting(String::valueOf)
              .containsExactly(expected.get(i));
          assertThat(event.toString()).doesNotContain(token);
        }
      }
      assertThat(meters.find("yris.room.kick").counters())
          .isNotEmpty()
          .allSatisfy(
              counter ->
                  assertThat(counter.getId().getTags())
                      .extracting(tag -> tag.getKey())
                      .containsExactly("result"));
    }
  }

  @Nested
  @DisplayName("Redis 장애")
  class RedisFailures {

    @Test
    @DisplayName("강퇴 스크립트가 실패하면 5xx이고 회수·사건이 없다")
    void failsWhenScriptFails() {
      doThrow(new QueryTimeoutException("redis down")).when(roomRedis).kick(R1, U1, U2);

      MvcTestResult result = kick(U1, R1, U2);

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();
    }

    @Test
    @DisplayName("스크립트가 반영된 뒤 응답이 끊기면 5xx·WARN unknown이고, 같은 요청을 다시 보내면 200으로 회수만 한다")
    void recoversLostReply() {
      double alreadyKickedBefore = counter("yris.room.kick", "result", "already_kicked");
      doAnswer(
              invocation -> {
                invocation.callRealMethod();
                throw new QueryTimeoutException("reply lost");
              })
          .when(roomRedis)
          .kick(R1, U1, U2);

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        MvcTestResult lost = kick(U1, R1, U2);

        assertThat(lost.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("WARN");
                  assertThat(event.keyValues()).containsEntry("result", "unknown");
                });
      }
      assertNoRevoke();
      assertThat(events.of(MemberKicked.class)).isEmpty();

      doCallRealMethod().when(roomRedis).kick(R1, U1, U2);
      assertThat(kick(U1, R1, U2)).hasStatusOk();

      verify(sessions, times(1)).revoke(R1, U2);
      assertThat(events.of(MemberKicked.class)).isEmpty();
      assertThat(counter("yris.room.kick", "result", "already_kicked"))
          .isEqualTo(alreadyKickedBefore + 1);
    }
  }
}
