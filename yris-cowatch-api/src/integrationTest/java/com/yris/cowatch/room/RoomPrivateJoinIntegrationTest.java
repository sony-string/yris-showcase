package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R2_JOIN_CODE;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 비번방 입장 — 대체 구현의 고정 비번방 R2(방장·참여 U2, 입장 코드 482913) 위에서 강퇴 선판정·코드 대조·사용자별 시도 횟수를 본다.
 *
 * <p>대조 호출 수는 해시기 스파이로, Redis 장애와 경합은 저장소 스파이로 넣는다. 시도 창 만료는 기다리지 않고 키를 지워 넣는다.
 */
class RoomPrivateJoinIntegrationTest extends RoomIntegrationTestSupport {

  private static final String WRONG = "000000";

  @MockitoSpyBean JoinCodeHasher hasher;
  @MockitoSpyBean RoomRedisRepository roomRedis;
  @Autowired RoomLifecycle lifecycle;

  /** 입장 — 코드 칸은 JSON 조각 그대로(null이면 본문 없음). */
  MvcTestResult joinWith(UUID user, String roomId, String codeJson) {
    var request =
        mvc.post()
            .uri("/v1/rooms/{roomId}/join", roomId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user));
    if (codeJson != null) {
      request =
          request
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"joinCode\": " + codeJson + "}");
    }
    return request.exchange();
  }

  MvcTestResult joinCode(UUID user, String roomId, String code) {
    return joinWith(user, roomId, JSON.writeValueAsString(code));
  }

  long attempts(UUID user) {
    String value = redis.opsForValue().get("cowatch:room:join-attempts:" + user);
    return value == null ? 0 : Long.parseLong(value);
  }

  String privateRoomOf(UUID host, String code) {
    MvcTestResult result =
        create(
            host,
            """
            {"title": "다른 비번방", "visibility": "PRIVATE", "cowatchTitleId": 17, "joinCode": %s,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """
                .formatted(JSON.writeValueAsString(code)));
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  void kickU3FromR2() {
    assertThat(joinCode(U3, R2, R2_JOIN_CODE)).hasStatusOk();
    MvcTestResult kicked =
        mvc.post()
            .uri("/v1/rooms/{roomId}/kick", R2)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U2))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"userId\": \"" + U3 + "\"}")
            .exchange();
    assertThat(kicked).hasStatusOk();
  }

  long participationRows(String roomId, UUID user) {
    return jdbc.sql(
            "SELECT count(*) FROM room_participation p JOIN room r ON r.id = p.room_id"
                + " WHERE r.room_uid = :uid AND p.user_uid = :u")
        .param("uid", uidOf(roomId))
        .param("u", user)
        .query(Long.class)
        .single();
  }

  void assertProblem(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status);
    assertThat(problemType(result)).isEqualTo(type);
  }

  @Nested
  @DisplayName("코드 대조")
  class Codes {

    @Test
    @DisplayName("맞는 코드면 200이고 참여자가 되며 입장 사건 한 번, 시도 횟수는 되돌려 0이다")
    void joinsWithRightCode() {
      MvcTestResult result = joinCode(U3, R2, R2_JOIN_CODE);

      assertThat(result).hasStatusOk();
      assertThat(redis.opsForSet().isMember(members(R2), U3.toString())).isTrue();
      assertThat(events.of(RoomJoined.class)).hasSize(1);
      assertThat(attempts(U3)).isZero();
    }

    @Test
    @DisplayName("대소문자가 다른 코드는 403 join-condition-failed이고 시도 횟수 1, 참여자 set은 그대로다")
    void rejectsWrongCase() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 U5가 만든다.
      String roomId = privateRoomOf(U5, "Abc123");

      MvcTestResult result = joinCode(U3, roomId, "abc123");

      assertProblem(result, HttpStatus.FORBIDDEN, "join-condition-failed");
      assertThat(attempts(U3)).isEqualTo(1);
      assertThat(redis.opsForSet().members(members(roomId))).containsExactly(U5.toString());
    }
  }

  @Nested
  @DisplayName("참여자·코드 없음·형식")
  class MembersAndFormat {

    @Test
    @DisplayName("참여자 U2는 코드 없이 200 EXISTING이고 입장 사건·시도 횟수 변화가 없다")
    void memberWithoutCode() {
      MvcTestResult result = joinWith(U2, R2, null);

      assertThat(result).hasStatusOk();
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(attempts(U2)).isZero();
    }

    @Test
    @DisplayName("참여자 U2가 틀린 코드면 403이고 참여·방장은 그대로, 시도 횟수 1이다")
    void memberWithWrongCode() {
      assertProblem(joinCode(U2, R2, WRONG), HttpStatus.FORBIDDEN, "join-condition-failed");

      assertThat(redis.opsForSet().isMember(members(R2), U2.toString())).isTrue();
      assertThat(redis.opsForHash().get(info(R2), "hostId")).isEqualTo(U2.toString());
      assertThat(attempts(U2)).isEqualTo(1);
    }

    @Test
    @DisplayName("참여자 U2가 맞는 코드면 200 EXISTING이고 입장 순서 점수는 그대로다")
    void memberWithRightCode() {
      assertThat(joinWith(U2, R2, null)).hasStatusOk();
      Double before = redis.opsForZSet().score(joinOrder(R2), U2.toString());

      assertThat(joinCode(U2, R2, R2_JOIN_CODE)).hasStatusOk();

      assertThat(redis.opsForZSet().score(joinOrder(R2), U2.toString())).isEqualTo(before);
      assertThat(events.of(RoomJoined.class)).isEmpty();
    }

    @Test
    @DisplayName("비참여자 U3가 코드 없이 오면 403이고 참여자 set·시도 횟수는 그대로, 결과는 CODE_REQUIRED로 남는다")
    void outsiderWithoutCode() {
      try (CapturedLogs logs = CapturedLogs.of(RoomCommandService.class)) {
        assertProblem(joinWith(U3, R2, null), HttpStatus.FORBIDDEN, "join-condition-failed");

        assertThat(logs.events())
            .filteredOn(event -> "room.join".equals(event.message()))
            .extracting(event -> event.keyValues().get("result"))
            .containsExactly("CODE_REQUIRED");
      }
      assertThat(redis.opsForSet().members(members(R2))).containsExactly(U2.toString());
      assertThat(attempts(U3)).isZero();
    }

    @Test
    @DisplayName("null 코드도 코드 없음이다")
    void nullIsNoCode() {
      assertProblem(joinWith(U3, R2, "null"), HttpStatus.FORBIDDEN, "join-condition-failed");
      assertThat(attempts(U3)).isZero();
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"abc 12", ""})
    @DisplayName("비참여자의 형식 위반 코드는 400이고 시도 횟수는 그대로다")
    void outsiderWithMalformedCode(String code) {
      assertProblem(joinCode(U3, R2, code), HttpStatus.BAD_REQUEST, "invalid-request");
      assertThat(attempts(U3)).isZero();
    }

    @Test
    @DisplayName("참여자의 빈 문자열 코드도 400이다 — 빈 제출로 재확인을 건너뛰지 못한다")
    void memberWithEmptyCode() {
      assertProblem(joinCode(U2, R2, ""), HttpStatus.BAD_REQUEST, "invalid-request");
      assertThat(attempts(U2)).isZero();
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"Abc123", "a b!"})
    @DisplayName("공개방에 실려 온 코드는 형식과 무관하게 보지 않고 새 참여 허용으로 입장한다")
    void publicRoomIgnoresCode(String code) {
      assertThat(joinCode(U3, R1, code)).hasStatusOk();

      verify(roomRedis).join(eq(R1), eq(U3), anyLong(), eq(true));
      verify(roomRedis, never()).reserveJoinAttempt(any(), any(), anyInt(), any());
    }
  }

  @Nested
  @DisplayName("강퇴자·끝난 방")
  class KickedAndEnded {

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"\"482913\"", "\"000000\"", "\"a b\"", "none"})
    @DisplayName("R2에서 강퇴된 U3는 맞는·틀린·형식 위반 코드·코드 없음 모두 403 kicked이고 시도·대조가 없다")
    void rejectsKickedFirst(String codeJson) {
      kickU3FromR2();
      clearInvocations(hasher);
      long before = attempts(U3);

      MvcTestResult result = joinWith(U3, R2, "none".equals(codeJson) ? null : codeJson);

      assertProblem(result, HttpStatus.FORBIDDEN, "kicked");
      assertThat(attempts(U3)).isEqualTo(before);
      verify(hasher, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("비번방에서 입장한 뒤 강퇴되면 맞는 코드로 다시 와도 403 kicked이고 시도 횟수는 그대로다")
    void kickedMemberCannotReturnWithCode() {
      kickU3FromR2();

      assertProblem(joinCode(U3, R2, R2_JOIN_CODE), HttpStatus.FORBIDDEN, "kicked");
      assertThat(attempts(U3)).isZero();
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"\"482913\"", "\"000000\"", "\"a b\"", "none"})
    @DisplayName("끝난 지 1시간 된 R2는 코드와 무관하게 409 room-ended이고 시도 횟수는 그대로다")
    void rejectsEndedRoom(String codeJson) {
      lifecycle.end(R2, "EMPTY_TIMEOUT");
      endedHoursAgo(R2, 1);

      MvcTestResult result = joinWith(U3, R2, "none".equals(codeJson) ? null : codeJson);

      assertProblem(result, HttpStatus.CONFLICT, "room-ended");
      assertThat(attempts(U3)).isZero();
    }

    @Test
    @DisplayName("끝난 지 25시간 된 R2는 404 room-not-found다")
    void notFoundAfterRetention() {
      lifecycle.end(R2, "EMPTY_TIMEOUT");
      endedHoursAgo(R2, 25);

      assertProblem(joinCode(U3, R2, R2_JOIN_CODE), HttpStatus.NOT_FOUND, "room-not-found");
    }
  }

  @Nested
  @DisplayName("복구")
  class Restore {

    @Test
    @DisplayName("Redis를 비운 뒤 맞는 코드면 복구가 RDS 해시를 채워 200이다")
    void restoresHashThenJoins() {
      flushRedis();

      assertThat(joinCode(U3, R2, R2_JOIN_CODE)).hasStatusOk();
      String rdsHash =
          jdbc.sql("SELECT join_code_hash FROM room WHERE room_uid = :uid")
              .param("uid", uidOf(R2))
              .query(String.class)
              .single();
      assertThat(redis.opsForHash().get(info(R2), "joinCodeHash")).isEqualTo(rdsHash);
    }

    @Test
    @DisplayName("Redis를 비운 뒤 틀린 코드면 403이다")
    void restoresHashThenRejects() {
      flushRedis();

      assertProblem(joinCode(U3, R2, WRONG), HttpStatus.FORBIDDEN, "join-condition-failed");
    }

    @Test
    @DisplayName("Redis를 비운 뒤 참여자 U2는 코드 없이 200 EXISTING이다")
    void restoresMembershipForMember() {
      flushRedis();

      assertThat(joinWith(U2, R2, null)).hasStatusOk();
      assertThat(events.of(RoomJoined.class)).isEmpty();
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"482913", "000000"})
    @DisplayName("강퇴 기록이 반영된 뒤 Redis를 비워도 강퇴된 U3는 코드와 무관하게 403 kicked이고 시도·대조가 없다")
    void keepsKickAfterRestore(String code) {
      kickU3FromR2();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () ->
                  assertThat(
                          jdbc.sql(
                                  "SELECT count(*) FROM room_participation p JOIN room r"
                                      + " ON r.id = p.room_id WHERE r.room_uid = :uid"
                                      + " AND p.user_uid = :u AND p.kicked_at IS NOT NULL")
                              .param("uid", uidOf(R2))
                              .param("u", U3)
                              .query(Long.class)
                              .single())
                      .isEqualTo(1));
      flushRedis();
      clearInvocations(hasher);

      assertProblem(joinCode(U3, R2, code), HttpStatus.FORBIDDEN, "kicked");
      assertThat(attempts(U3)).isZero();
      verify(hasher, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("Redis 유실로 참여가 복구되지 않은 참여자는 코드 없이 오면 403 join-condition-failed다")
    void lostMembershipNeedsCode() {
      assertThat(joinCode(U3, R2, R2_JOIN_CODE)).hasStatusOk();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(participationRows(R2, U3)).isEqualTo(1));
      jdbc.sql(
              "DELETE FROM room_participation WHERE user_uid = :u AND room_id ="
                  + " (SELECT id FROM room WHERE room_uid = :uid)")
          .param("u", U3)
          .param("uid", uidOf(R2))
          .update();
      flushRedis();

      assertProblem(joinWith(U3, R2, null), HttpStatus.FORBIDDEN, "join-condition-failed");
    }
  }

  @Nested
  @DisplayName("경합")
  class Races {

    @Test
    @DisplayName("대조 뒤 입장 스크립트 전에 방이 끝나면 409이고 되돌린 시도 횟수는 그대로, 참여는 없다")
    void endAfterMatch() {
      doAnswer(
              invocation -> {
                Object released = invocation.callRealMethod();
                lifecycle.end(R2, "EMPTY_TIMEOUT");
                return released;
              })
          .when(roomRedis)
          .releaseJoinAttempt(U3, null);

      assertProblem(joinCode(U3, R2, R2_JOIN_CODE), HttpStatus.CONFLICT, "room-ended");

      assertThat(attempts(U3)).isZero();
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(participationRows(R2, U3)).isZero();
    }

    @Test
    @DisplayName("대조 뒤 입장 스크립트 전에 강퇴 set에 들면 403 kicked이고 참여는 없다")
    void kickAfterMatch() {
      doAnswer(
              invocation -> {
                Object released = invocation.callRealMethod();
                redis.opsForSet().add(kicked(R2), U3.toString());
                return released;
              })
          .when(roomRedis)
          .releaseJoinAttempt(U3, null);

      assertProblem(joinCode(U3, R2, R2_JOIN_CODE), HttpStatus.FORBIDDEN, "kicked");

      assertThat(redis.opsForSet().isMember(members(R2), U3.toString())).isFalse();
      assertThat(events.of(RoomJoined.class)).isEmpty();
    }

    @Test
    @DisplayName("같은 사용자의 맞는 코드 2건이 동시에 와도 둘 다 200이고 입장 사건·참여 행은 하나다")
    void concurrentRightCodes() throws Exception {
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        Callable<Integer> attempt = () -> joinCode(U3, R2, R2_JOIN_CODE).getResponse().getStatus();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : pool.invokeAll(List.of(attempt, attempt))) {
          statuses.add(future.get());
        }

        assertThat(statuses).containsExactly(200, 200);
        assertThat(events.of(RoomJoined.class)).hasSize(1);
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(participationRows(R2, U3)).isEqualTo(1));
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Nested
  @DisplayName("장애")
  class Failures {

    @Test
    @DisplayName("시도 예약 스크립트가 실패하면 5xx이고 대조하지 않는다")
    void failsWhenReserveFails() {
      doThrow(new QueryTimeoutException("redis down"))
          .when(roomRedis)
          .reserveJoinAttempt(eq(U3), any(), anyInt(), any());

      MvcTestResult result = joinCode(U3, R2, R2_JOIN_CODE);

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      verify(hasher, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("대조 중 예외가 나면 5xx이고 참여·입장 사건 없이 시도 횟수 +1이 남는다")
    void keepsAttemptWhenMatchFails() {
      doThrow(new IllegalStateException("hash boom"))
          .when(hasher)
          .matches(anyString(), anyString());

      MvcTestResult result = joinCode(U3, R2, R2_JOIN_CODE);

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(redis.opsForSet().members(members(R2))).containsExactly(U2.toString());
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(attempts(U3)).isEqualTo(1);
    }

    @Test
    @DisplayName("맞는 코드 뒤 되돌림 스크립트가 실패하면 5xx이고 참여·입장 사건 없이 시도 횟수 +1이 남는다")
    void keepsAttemptWhenReleaseFails() {
      doThrow(new QueryTimeoutException("redis down")).when(roomRedis).releaseJoinAttempt(U3, null);

      MvcTestResult result = joinCode(U3, R2, R2_JOIN_CODE);

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(redis.opsForSet().members(members(R2))).containsExactly(U2.toString());
      assertThat(events.of(RoomJoined.class)).isEmpty();
      assertThat(attempts(U3)).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("이용 사건")
  class UsageEvents {

    private String outcomeOf(CapturedLogs logs) {
      List<java.util.Map<String, Object>> lines = usage(logs, "room_join");
      assertThat(lines).hasSize(1);
      return (String) lines.getFirst().get("outcome");
    }

    @Test
    @DisplayName("비참여자가 코드 없이 오면 403 outcome=code_required")
    void recordsCodeRequired() {
      try (CapturedLogs logs = usageLogs()) {
        assertProblem(joinWith(U3, R2, null), HttpStatus.FORBIDDEN, "join-condition-failed");

        assertThat(outcomeOf(logs)).isEqualTo("code_required");
      }
    }

    @Test
    @DisplayName("형식은 맞는 틀린 코드는 403 outcome=wrong_code")
    void recordsWrongCode() {
      try (CapturedLogs logs = usageLogs()) {
        assertProblem(joinCode(U3, R2, WRONG), HttpStatus.FORBIDDEN, "join-condition-failed");

        assertThat(outcomeOf(logs)).isEqualTo("wrong_code");
      }
    }

    @Test
    @DisplayName("형식 위반 코드는 400 outcome=code_format_invalid")
    void recordsFormatInvalid() {
      try (CapturedLogs logs = usageLogs()) {
        assertProblem(joinCode(U3, R2, "ab"), HttpStatus.BAD_REQUEST, "invalid-request");

        assertThat(outcomeOf(logs)).isEqualTo("code_format_invalid");
      }
    }

    @Test
    @DisplayName("비번방 강퇴자는 403 outcome=kicked")
    void recordsKicked() {
      kickU3FromR2();
      try (CapturedLogs logs = usageLogs()) {
        assertProblem(joinCode(U3, R2, R2_JOIN_CODE), HttpStatus.FORBIDDEN, "kicked");

        assertThat(outcomeOf(logs)).isEqualTo("kicked");
      }
    }
  }
}
