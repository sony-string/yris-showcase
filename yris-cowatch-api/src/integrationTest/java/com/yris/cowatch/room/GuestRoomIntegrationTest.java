package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.profile.GuestAccessLedger;
import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.guest.repository.GuestRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 비회원 토큰의 방 REST — 입장·운영 기록·이름·회원 전용 관문·비번방 IP 키·이용 사건. */
@TestPropertySource(properties = "yris.cors.allowed-origins=https://yris.live")
class GuestRoomIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean GuestAccessLedger ledger;
  @MockitoSpyBean GuestRepository guestRepository;

  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final String NICKNAME = "졸린고양이";
  private static final String CODE = "004213";
  private static final String CLIENT_IP = "203.0.113.7";
  private static final String USER_AGENT = "Mozilla/5.0 (guest-room-it)";

  private static String guestToken(UUID guestId) {
    return TestTokens.guestAccess(guestId, NICKNAME, CODE);
  }

  private MvcTestResult guestJoin(UUID guestId, String roomId, String joinCode) {
    var request =
        mvc.post()
            .uri("/v1/rooms/{roomId}/join", roomId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + guestToken(guestId))
            .header("X-Forwarded-For", CLIENT_IP)
            .header(HttpHeaders.USER_AGENT, USER_AGENT);
    if (joinCode != null) {
      request =
          request
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"joinCode\": \"" + joinCode + "\"}");
    }
    return request.exchange();
  }

  @Nested
  @DisplayName("입장")
  class Join {

    @Autowired GuestRoomNames roomNames;

    @Test
    @DisplayName("공개방에 들어가고 운영 기록에 번호·방·접속 IP·User-Agent를 한 줄 남긴다")
    void joinsAndLogsAccess() {
      try (CapturedLogs logs = CapturedLogs.named("yris.guest-access")) {
        assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.message()).isEqualTo("guest.join");
                  assertThat(event.keyValues())
                      .containsEntry("guestId", GUEST)
                      .containsEntry("roomId", R1)
                      .containsEntry("clientIp", CLIENT_IP)
                      .containsEntry("userAgent", USER_AGENT)
                      .doesNotContainKey("nickname");
                });
      }
      assertThat(
              redis.opsForSet().isMember("cowatch:room:room:" + R1 + ":members", GUEST.toString()))
          .isTrue();
    }

    @Test
    @DisplayName("회원 입장은 비회원 운영 기록을 남기지 않는다")
    void memberJoinLeavesNoGuestLog() {
      try (CapturedLogs logs = CapturedLogs.named("yris.guest-access")) {
        assertThat(join(U2, R1)).hasStatusOk();

        assertThat(logs.events()).isEmpty();
      }
    }

    @Test
    @DisplayName("비회원이 들어오면 토큰의 이름이 아닌 그 방 이름을 정하고, 방장은 그대로 회원이다")
    void guestNamedPerRoomOnJoin() {
      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

      com.yris.cowatch.common.profile.DisplayName name =
          roomNames.names(R1, List.of(GUEST)).get(GUEST);

      assertThat(name).isNotNull();
      assertThat(name.nickname()).isNotEqualTo(NICKNAME);
      assertThat(json(get(U1, R1)).get("host").get("userId").asString()).isEqualTo(U1.toString());
    }

    @Test
    @DisplayName("입장 이용 사건은 logged_in=false다")
    void usageEventIsNotLoggedIn() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

        assertThat(usage(logs, "room_join"))
            .singleElement()
            .satisfies(event -> assertThat(event).containsEntry("logged_in", false));
      }
    }

    @Test
    @DisplayName("회원 입장 이용 사건은 그대로 logged_in=true다")
    void memberUsageEventStaysLoggedIn() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(join(U2, R1)).hasStatusOk();

        assertThat(usage(logs, "room_join"))
            .singleElement()
            .satisfies(event -> assertThat(event).containsEntry("logged_in", true));
      }
    }
  }

  @Nested
  @DisplayName("비회원 기록 표")
  class AccessRecords {

    @Test
    @DisplayName("입장하면 비회원 행과 접속 기록(JOIN·방·IP·User-Agent)을 남긴다 — 기록은 입장 응답 뒤 따로 쓴다")
    void recordsJoin() {
      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () ->
                  assertThat(accessRows())
                      .singleElement()
                      .satisfies(
                          row ->
                              assertThat(row)
                                  .containsEntry("kind", "JOIN")
                                  .containsEntry("room_id", R1)
                                  .containsEntry("client_ip", CLIENT_IP)
                                  .containsEntry("user_agent", USER_AGENT)));
      assertThat(jdbc.sql("SELECT count(*) FROM guest").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 방·같은 IP의 입장을 되풀이해도 5분 안에는 한 번만 기록한다")
    void dedupsRepeatedJoin() {
      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> accessRows().size() == 1);

      for (int i = 0; i < 5; i++) {
        assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();
      }

      Awaitility.await()
          .during(Duration.ofMillis(500))
          .atMost(Duration.ofSeconds(3))
          .until(() -> accessRows().size() == 1);
    }

    @Test
    @DisplayName("기록부 쓰기가 실패해도 입장은 성공한다")
    void joinSurvivesLedgerFailure() {
      doThrow(new IllegalStateException("db down")).when(ledger).record(any());

      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

      assertThat(
              redis.opsForSet().isMember("cowatch:room:room:" + R1 + ":members", GUEST.toString()))
          .isTrue();
    }

    @Test
    @DisplayName("기록 쓰기가 실패하면 5분 표지를 지워, 창 안의 다음 입장에서 비회원 행과 접속 기록이 생긴다")
    void retriesAfterWriteFailure() {
      doThrow(new QueryTimeoutException("db down"))
          .doCallRealMethod()
          .when(guestRepository)
          .insertAccess(any());

      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> verify(guestRepository).insertAccess(any()));
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> redis.keys("cowatch:guest-access:" + GUEST + ":*").isEmpty());
      assertThat(jdbc.sql("SELECT count(*) FROM guest").query(Integer.class).single()).isZero();

      assertThat(guestJoin(GUEST, R1, null)).hasStatusOk();

      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> accessRows().size() == 1);
      assertThat(jdbc.sql("SELECT count(*) FROM guest").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @DisplayName("회원 입장은 비회원 표에 아무것도 남기지 않는다")
    void memberJoinLeavesNoGuestRow() {
      assertThat(join(U2, R1)).hasStatusOk();

      assertThat(jdbc.sql("SELECT count(*) FROM guest").query(Integer.class).single()).isZero();
    }

    private List<Map<String, Object>> accessRows() {
      return jdbc.sql(
              "SELECT kind, room_id, client_ip, user_agent FROM guest_access"
                  + " WHERE guest_uid = :id ORDER BY id")
          .param("id", GUEST)
          .query()
          .listOfRows();
    }
  }

  @Nested
  @DisplayName("회원 전용")
  class MemberOnly {

    @Test
    @DisplayName("방 만들기는 403 member-required이고 방 행이 생기지 않는다")
    void cannotCreateRoom() {
      Integer before = jdbc.sql("SELECT count(*) FROM room").query(Integer.class).single();

      MvcTestResult result =
          createWithToken(guestToken(GUEST), roomBody("비회원 방", 17, 4127, 4138), Map.of());

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("member-required");
      assertThat(jdbc.sql("SELECT count(*) FROM room").query(Integer.class).single())
          .isEqualTo(before);
    }

    @Test
    @DisplayName("차단 네 경로는 403 member-required다")
    void cannotBlock() {
      String bearer = "Bearer " + guestToken(GUEST);
      for (MvcTestResult result :
          List.of(
              mvc.get()
                  .uri("/v1/blocked-users")
                  .header(HttpHeaders.AUTHORIZATION, bearer)
                  .exchange(),
              mvc.get()
                  .uri("/v1/blocked-users/profiles")
                  .header(HttpHeaders.AUTHORIZATION, bearer)
                  .exchange(),
              mvc.put()
                  .uri("/v1/blocked-users/{userId}", U2)
                  .header(HttpHeaders.AUTHORIZATION, bearer)
                  .exchange(),
              mvc.delete()
                  .uri("/v1/blocked-users/{userId}", U2)
                  .header(HttpHeaders.AUTHORIZATION, bearer)
                  .exchange())) {
        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(problemType(result)).isEqualTo("member-required");
      }
    }

    @Test
    @DisplayName("회원은 비회원 번호를 차단할 수 있다")
    void memberCanBlockGuest() {
      assertThat(
              mvc.put()
                  .uri("/v1/blocked-users/{userId}", GUEST)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U1)))
          .hasStatusOk();
    }
  }
}
