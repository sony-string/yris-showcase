package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.yris.cowatch.common.profile.GuestAccessLedger;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.WebSocketHttpHeaders;

/** 비회원 토큰의 실시간 연결 — 접속 인증·CONNECTED의 user-name·운영 기록·이용 사건·바뀐 키 조합 거부. */
class GuestConnectIntegrationTest extends RealtimeTestSupport {

  @Autowired JdbcClient jdbcClient;
  @MockitoSpyBean GuestAccessLedger ledger;

  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final String CLIENT_IP = "203.0.113.7";
  private static final String USER_AGENT = "Mozilla/5.0 (guest-connect-it)";

  private StompTestClient openWithHandshake() throws Exception {
    WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
    headers.add("X-Forwarded-For", CLIENT_IP);
    headers.add("User-Agent", USER_AGENT);
    StompTestClient client = StompTestClient.open(port, headers);
    clients.add(client);
    return client;
  }

  @Test
  @DisplayName("비회원 토큰으로 접속하면 CONNECTED의 user-name이 비회원 번호(sub)다 — 회원과 같은 검사")
  void connectsWithGuestSubAsUserName() throws Exception {
    StompTestClient.Frame connected =
        openWithHandshake().connect(TestTokens.guestAccess(GUEST, "졸린고양이", "004213"));

    assertThat(connected.command()).isEqualTo("CONNECTED");
    assertThat(connected.header("user-name")).isEqualTo(GUEST.toString());
  }

  @Test
  @DisplayName("연결 표는 비회원 토큰의 연결을 비회원으로, 회원 토큰의 연결을 회원으로 싣는다 — 세션 속성이 아니라 토큰 검증 결과로 정한다")
  void registersGuestFlagFromToken() throws Exception {
    openWithHandshake().connect(TestTokens.guestAccess(GUEST, "졸린고양이", "004213"));
    UUID member = UUID.randomUUID();
    openWithHandshake().connect(TestTokens.access(member));

    assertThat(registry.connectionsOf(GUEST))
        .singleElement()
        .satisfies(c -> assertThat(c.guest()).isTrue());
    assertThat(registry.connectionsOf(member))
        .singleElement()
        .satisfies(c -> assertThat(c.guest()).isFalse());
  }

  @Test
  @DisplayName("접속 때 운영 기록에 비회원 번호·접속 IP·User-Agent를 한 줄 남기고 이름을 비회원 명부에 둔다")
  void logsGuestConnection() throws Exception {
    try (CapturedLogs logs = CapturedLogs.named("yris.guest-access")) {
      openWithHandshake().connect(TestTokens.guestAccess(GUEST, "졸린고양이", "004213"));

      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.message()).isEqualTo("guest.connect");
                assertThat(event.keyValues())
                    .containsEntry("guestId", GUEST)
                    .containsEntry("clientIp", CLIENT_IP)
                    .containsEntry("userAgent", USER_AGENT);
              });
    }
    assertThat(redis.opsForValue().get("cowatch:guest:" + GUEST)).contains("졸린고양이", "004213");
  }

  @Test
  @DisplayName("접속하면 비회원 행과 접속 기록(CONNECT·방 없음·IP·User-Agent)을 남긴다")
  void recordsConnection() throws Exception {
    // 이 클래스의 다른 시험도 같은 번호로 접속하므로 이 시험만의 번호를 쓴다 — 접속 기록이 한 행이어야 한다.
    UUID guest = UUID.randomUUID();
    openWithHandshake().connect(TestTokens.guestAccess(guest, "졸린고양이", "004213"));

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(
            () ->
                assertThat(
                        jdbcClient
                            .sql(
                                "SELECT kind, room_id, client_ip, user_agent FROM guest_access"
                                    + " WHERE guest_uid = :id")
                            .param("id", guest)
                            .query()
                            .listOfRows())
                    .singleElement()
                    .satisfies(
                        row ->
                            assertThat(row)
                                .containsEntry("kind", "CONNECT")
                                .containsEntry("room_id", null)
                                .containsEntry("client_ip", CLIENT_IP)
                                .containsEntry("user_agent", USER_AGENT)));
    assertThat(
            jdbcClient
                .sql("SELECT count(*) FROM guest WHERE guest_uid = :id")
                .param("id", guest)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("기록부(RDS)가 멈춰 있어도 비회원 접속은 기다리지 않고 CONNECTED를 받는다 — 기록은 따로 쓴다")
  void connectDoesNotWaitForLedger() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              release.await(10, TimeUnit.SECONDS);
              return null;
            })
        .when(ledger)
        .record(any());
    try {
      long started = System.nanoTime();

      StompTestClient.Frame connected =
          openWithHandshake().connect(TestTokens.guestAccess(UUID.randomUUID(), "졸린고양이", "004213"));

      assertThat(connected.command()).isEqualTo("CONNECTED");
      assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    } finally {
      release.countDown();
    }
  }

  @Test
  @DisplayName("회원 접속은 비회원 운영 기록을 남기지 않는다")
  void memberConnectionLeavesNoGuestLog() throws Exception {
    try (CapturedLogs logs = CapturedLogs.named("yris.guest-access")) {
      connected(U1);

      assertThat(logs.events()).isEmpty();
    }
  }

  @Test
  @DisplayName("비회원 연결의 connect 이용 사건은 logged_in=false다")
  void usageEventIsNotLoggedIn() throws Exception {
    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      openWithHandshake().connect(TestTokens.guestAccess(GUEST, "졸린고양이", "004213"));

      List<Map<String, Object>> connects =
          logs.events().stream()
              .filter(event -> event.message().equals("cowatch.connect"))
              .map(CapturedLogs.Event::keyValues)
              .toList();
      assertThat(connects)
          .singleElement()
          .satisfies(event -> assertThat(event).containsEntry("logged_in", false));
    }
  }

  @Test
  @DisplayName("회원 키로 서명한 kind=GUEST 토큰은 unauthenticated로 거부한다")
  void rejectsGuestKindOnMemberKey() throws Exception {
    String swapped =
        TestTokens.sign(
            TestTokens.LOCAL_SECRET,
            TestTokens.accessClaims(GUEST.toString(), Duration.ofMinutes(10))
                .claim("kind", "GUEST")
                .claim("nickname", "졸린고양이")
                .claim("nicknameCode", "004213")
                .build());
    StompTestClient client = open();

    StompTestClient.Frame frame = client.connect(swapped);

    assertThat(frame.command()).isEqualTo("ERROR");
    assertThat(frame.header("message")).isEqualTo("unauthenticated");
  }
}
