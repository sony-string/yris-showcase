package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 연결 수립 — 접속 인증·하트비트·{@code x-client}·핸드셰이크 정보·CONNECT 대기·프레임 크기·압축·대체 구현 Origin. */
class ConnectIntegrationTest extends RealtimeTestSupport {

  @Autowired
  @Qualifier("brokerMessageConverter")
  CompositeMessageConverter brokerMessageConverter;

  @Autowired JsonMapper jsonMapper;

  @Autowired
  @Qualifier("clientOutboundChannel")
  ExecutorSubscribableChannel clientOutbound;

  /** R1 알림 목적지를 구독하고 동기화 목적지로 SEND 해 테스트 핸들러가 받은 것을 돌려준다. */
  private RealtimeProbes.Arrival sendThroughProbe(StompTestClient client) throws Exception {
    client.subscribeConfirmed("room", topic(R1, "room"));
    client.sendTo(app(R1, "sync"), "probe-1", "{}");
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !probe.arrivals.isEmpty());
    return probe.arrivals.getFirst();
  }

  @Nested
  @DisplayName("접속 인증")
  class Authentication {

    @Test
    @DisplayName(
        "대체 토큰·하트비트 10000·x-client로 접속하면 CONNECTED에 user-name과 하트비트가 실리고, "
            + "핸들러의 사용자·x-client가 그 값이며 로컬 표 1건·connect ok +1")
    void connectsAndIdentifies() throws Exception {
      double okBefore = counter("yris.realtime.connect", "result", "ok");
      StompTestClient client = open();

      StompTestClient.Frame connected =
          client.connect("Bearer " + TestTokens.access(U1), "10000,10000", "test-client/0.1");

      assertThat(connected.command()).isEqualTo("CONNECTED");
      assertThat(connected.header("user-name")).isEqualTo(U1.toString());
      assertThat(connected.header("heart-beat")).isEqualTo("10000,10000");
      RealtimeProbes.Arrival arrival = sendThroughProbe(client);
      assertThat(arrival.user()).isEqualTo(U1.toString());
      assertThat(arrival.xClient()).isEqualTo("test-client/0.1");
      assertThat(registry.connections())
          .singleElement()
          .satisfies(c -> assertThat(c.userId()).isEqualTo(U1));
      assertThat(counter("yris.realtime.connect", "result", "ok")).isEqualTo(okBefore + 1);
    }

    static Stream<Arguments> invalidTokens() {
      String subject = UUID.randomUUID().toString();
      return Stream.of(
          Arguments.of(
              "만료",
              "Bearer "
                  + TestTokens.sign(
                      TestTokens.LOCAL_SECRET,
                      TestTokens.accessClaims(subject, Duration.ofMinutes(-1)).build())),
          Arguments.of(
              "다른 서명",
              "Bearer "
                  + TestTokens.sign(
                      "another-secret-another-secret-another-secret",
                      TestTokens.accessClaims(subject, Duration.ofMinutes(10)).build())),
          Arguments.of(
              "sub가 UUID 아님",
              "Bearer "
                  + TestTokens.sign(
                      TestTokens.LOCAL_SECRET,
                      TestTokens.accessClaims("not-a-uuid", Duration.ofMinutes(10)).build())),
          Arguments.of(
              "jti 있음",
              "Bearer "
                  + TestTokens.sign(
                      TestTokens.LOCAL_SECRET,
                      TestTokens.accessClaims(subject, Duration.ofMinutes(10))
                          .jwtID("j-1")
                          .build())),
          Arguments.of(
              "purpose 토큰",
              "Bearer "
                  + TestTokens.sign(
                      TestTokens.LOCAL_SECRET,
                      TestTokens.accessClaims(subject, Duration.ofMinutes(10))
                          .claim("purpose", "reset")
                          .build())),
          Arguments.of("Authorization 없음", null),
          Arguments.of("Bearer 없는 값", TestTokens.access(UUID.randomUUID())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokens")
    @DisplayName(
        "토큰이 어긋나면 ERROR unauthenticated(JSON 본문 status 401·destination·requestId null) 뒤 1002로 닫히고 로컬 표는 비어 있다")
    void rejectsInvalidToken(String label, String authorization) throws Exception {
      StompTestClient client = open();

      StompTestClient.Frame error = client.connect(authorization, "10000,10000", null);

      assertThat(error.command()).isEqualTo("ERROR");
      assertThat(error.header("message")).isEqualTo("unauthenticated");
      assertThat(error.header("content-type")).startsWith("application/json");
      JsonNode body = json(error.body());
      assertThat(body.get("type").asString()).isEqualTo("unauthenticated");
      assertThat(body.get("status").asInt()).isEqualTo(401);
      assertThat(body.get("destination").isNull()).isTrue();
      assertThat(body.get("requestId").isNull()).isTrue();
      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
      assertThat(registry.connections()).isEmpty();
    }

    @Test
    @DisplayName("거부 ERROR는 세션 라우팅 헤더에 그 소켓의 connectionId를 싣고 나간다")
    void routesRejectionToItsSession() throws Exception {
      StompTestClient client = open();
      // 업그레이드 응답을 받은 뒤 서버가 소켓 표에 올리기까지 틈이 있다.
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 1);
      String connectionId = sockets.openIds().getFirst();
      List<String> errorSessions = new CopyOnWriteArrayList<>();
      outboundHook().onSend =
          message -> {
            if (StompHeaderAccessor.wrap(message).getCommand() == StompCommand.ERROR) {
              errorSessions.add(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()));
            }
            return message;
          };
      try {
        assertThat(client.connect(null, "10000,10000", null).command()).isEqualTo("ERROR");
      } finally {
        outboundHook().reset();
      }

      assertThat(errorSessions).containsExactly(connectionId);
    }

    @Test
    @DisplayName(
        "거부될 CONNECT 8개와 통과할 CONNECT 8개를 한꺼번에 보내도 ERROR는 거부된 연결에만, CONNECTED는 통과한 연결에만 한 번씩 간다")
    void keepsRejectionsApartUnderConcurrentConnects() throws Exception {
      List<StompTestClient> accepted = new ArrayList<>();
      List<StompTestClient> rejected = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        accepted.add(open());
        rejected.add(open());
      }
      List<Callable<Void>> connects = new ArrayList<>();
      for (StompTestClient client : accepted) {
        String authorization = "Bearer " + TestTokens.access(UUID.randomUUID());
        connects.add(
            () -> {
              client.sendConnect(authorization, "10000,10000", null);
              return null;
            });
      }
      for (StompTestClient client : rejected) {
        connects.add(
            () -> {
              client.sendConnect(null, "10000,10000", null);
              return null;
            });
      }
      Collections.shuffle(connects);

      try (ExecutorService pool = Executors.newFixedThreadPool(connects.size())) {
        for (Future<Void> sent : pool.invokeAll(connects)) {
          sent.get();
        }
      }

      for (StompTestClient client : rejected) {
        assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
      }
      for (StompTestClient client : accepted) {
        client.await(f -> f.is("CONNECTED"));
      }
      Thread.sleep(QUIET.toMillis());
      for (StompTestClient client : rejected) {
        assertThat(client.count(f -> f.is("ERROR"))).isEqualTo(1);
        assertThat(client.count(f -> f.is("CONNECTED"))).isZero();
      }
      for (StompTestClient client : accepted) {
        assertThat(client.count(f -> f.is("CONNECTED"))).isEqualTo(1);
        assertThat(client.count(f -> f.is("ERROR"))).isZero();
        assertThat(client.isOpen()).isTrue();
      }
    }

    @Test
    @DisplayName("만료 토큰으로 거부된 직후 새 토큰으로 다시 접속하면 CONNECTED다")
    void reconnectsWithRenewedToken() throws Exception {
      UUID user = UUID.randomUUID();
      StompTestClient expired = open();
      assertThat(
              expired
                  .connect(
                      "Bearer "
                          + TestTokens.sign(
                              TestTokens.LOCAL_SECRET,
                              TestTokens.accessClaims(user.toString(), Duration.ofMinutes(-1))
                                  .build()),
                      "10000,10000",
                      null)
                  .command())
          .isEqualTo("ERROR");

      assertThat(open().connect(TestTokens.access(user)).command()).isEqualTo("CONNECTED");
    }

    @Test
    @DisplayName("수명 2초 토큰으로 연결·구독한 뒤 3초가 지나 SEND 해도 연결이 유지되고 핸들러에 닿는다")
    void keepsConnectionAfterTokenExpiry() throws Exception {
      StompTestClient client = open();
      String shortLived =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(U1.toString(), Duration.ofSeconds(2)).build());
      assertThat(client.connect("Bearer " + shortLived, "10000,10000", null).command())
          .isEqualTo("CONNECTED");
      client.subscribeConfirmed("room", topic(R1, "room"));

      Thread.sleep(3000);
      client.sendTo(app(R1, "sync"), "late-1", "{}");

      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !probe.arrivals.isEmpty());
      assertThat(client.isOpen()).isTrue();
    }

    @Test
    @DisplayName("STOMP 1.2의 STOMP 명령으로 토큰 없이 접속하면 CONNECT와 같이 unauthenticated로 거부한다")
    void rejectsStompCommandWithoutToken() throws Exception {
      StompTestClient client = open();

      client.send(
          "STOMP",
          Map.of("accept-version", "1.2", "host", "localhost", "heart-beat", "10000,10000"),
          null);

      StompTestClient.Frame error = client.await(f -> f.is("ERROR"));
      assertThat(error.header("message")).isEqualTo("unauthenticated");
      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
    }

    @Test
    @DisplayName("STOMP 1.2의 STOMP 명령으로 유효한 토큰과 함께 접속하면 CONNECTED다")
    void acceptsStompCommandWithToken() throws Exception {
      StompTestClient client = open();

      client.send(
          "STOMP",
          Map.of(
              "accept-version", "1.2",
              "host", "localhost",
              "heart-beat", "10000,10000",
              "Authorization", "Bearer " + TestTokens.access(U1)),
          null);

      StompTestClient.Frame connected = client.await(f -> f.is("CONNECTED") || f.is("ERROR"));
      assertThat(connected.command()).isEqualTo("CONNECTED");
      assertThat(connected.header("user-name")).isEqualTo(U1.toString());
    }
  }

  @Nested
  @DisplayName("하트비트")
  class Heartbeat {

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"0,10000", "none", "10001,10000", "30000,10000"})
    @DisplayName("클라이언트 송신 하트비트가 0·없음·10000 초과면 ERROR heartbeat-required(status 400) 뒤 1002다")
    void rejectsOutOfRange(String heartbeat) throws Exception {
      StompTestClient client = open();

      StompTestClient.Frame error =
          client.connect(
              "Bearer " + TestTokens.access(U1), "none".equals(heartbeat) ? null : heartbeat, null);

      assertThat(error.command()).isEqualTo("ERROR");
      assertThat(error.header("message")).isEqualTo("heartbeat-required");
      assertThat(json(error.body()).get("status").asInt()).isEqualTo(400);
      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"1,10000", "10000,10000"})
    @DisplayName("클라이언트 송신 하트비트가 1이나 10000이면 CONNECTED다")
    void acceptsBoundaries(String heartbeat) throws Exception {
      assertThat(open().connect("Bearer " + TestTokens.access(U1), heartbeat, null).command())
          .isEqualTo("CONNECTED");
    }
  }

  @Nested
  @DisplayName("x-client와 핸드셰이크 정보")
  class ConnectionAttributes {

    static Stream<Arguments> clients() {
      return Stream.of(
          Arguments.of("64자 ASCII", "a".repeat(64), "a".repeat(64)),
          Arguments.of("65자", "a".repeat(65), null),
          Arguments.of("한글 포함", "확장/1.0", null),
          Arguments.of("제어 문자 포함", "ext\t1.0", null),
          Arguments.of("헤더 없음", null, null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clients")
    @DisplayName("x-client는 64자 이하·인쇄 가능한 ASCII일 때만 남고, 다섯 모두 CONNECTED다")
    void keepsOnlyValidClient(String label, String header, String expected) throws Exception {
      StompTestClient client = open();

      assertThat(client.connect("Bearer " + TestTokens.access(U1), "10000,10000", header).command())
          .isEqualTo("CONNECTED");

      assertThat(sendThroughProbe(client).xClient()).isEqualTo(expected);
    }

    static Stream<Arguments> forwardedFor() {
      return Stream.of(
          Arguments.of("사설 사이의 공인", "10.0.0.5, 203.0.113.7, 10.1.1.1", "203.0.113.7"),
          Arguments.of("헤더 없음", null, "remote"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forwardedFor")
    @DisplayName("clientIp는 X-Forwarded-For를 오른쪽부터 읽은 첫 공인 주소, 없으면 원격 주소다")
    void resolvesClientIp(String label, String forwardedFor, String expected) throws Exception {
      WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
      if (forwardedFor != null) {
        headers.add("X-Forwarded-For", forwardedFor);
      }
      StompTestClient client = StompTestClient.open(port, headers);
      clients.add(client);
      client.connect(TestTokens.access(U1));

      String clientIp = sendThroughProbe(client).clientIp();

      if ("remote".equals(expected)) {
        assertThat(clientIp).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
      } else {
        assertThat(clientIp).isEqualTo(expected);
      }
    }

    @ParameterizedTest(name = "{0}자")
    @ValueSource(ints = {256, 257})
    @DisplayName("userAgent는 256자까지 그대로, 257자는 앞 256자로 자른다")
    void truncatesUserAgent(int length) throws Exception {
      WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
      String userAgent = "u".repeat(length);
      headers.add("User-Agent", userAgent);
      StompTestClient client = StompTestClient.open(port, headers);
      clients.add(client);
      client.connect(TestTokens.access(U1));

      assertThat(sendThroughProbe(client).userAgent()).isEqualTo(userAgent.substring(0, 256));
    }
  }

  @Nested
  @DisplayName("CONNECT 대기·프레임 크기")
  class Protocol {

    @Test
    @DisplayName(
        "업그레이드 뒤 아무것도 보내지 않으면 CONNECT 대기(1초)가 지난 뒤 4500으로 닫히고 closed connect-timeout +1, 로그는 남지 않는다")
    void closesSocketWithoutConnect() throws Exception {
      double before = counter("yris.realtime.closed", "reason", "connect-timeout");
      try (CapturedLogs logs = CapturedLogs.root()) {
        long opened = System.nanoTime();
        StompTestClient client = open();

        // 검사가 0.5초 고정 지연이라 닫힘은 1.0~1.5초에 퍼진다 — 느린 러너의 실행 지연까지 넉넉히 기다리고, 대기 전에는 닫지 않았음을 본다.
        CloseStatus status = client.closeStatus(Duration.ofSeconds(3));

        assertThat(status.getCode()).isEqualTo(4500);
        assertThat(Duration.ofNanos(System.nanoTime() - opened))
            .isGreaterThanOrEqualTo(Duration.ofMillis(900));
        Awaitility.await()
            .atMost(Duration.ofSeconds(2))
            .until(
                () -> counter("yris.realtime.closed", "reason", "connect-timeout") == before + 1);
        assertThat(logs.events())
            .noneMatch(
                e ->
                    e.loggerName().startsWith("com.yris.cowatch")
                        || e.loggerName().startsWith("org.springframework.web.socket")
                        || e.loggerName().startsWith("org.springframework.messaging"));
      }
    }

    @Test
    @DisplayName("CONNECT 전에 SEND를 보내면 ERROR 뒤 1002로 닫히고 로그는 남지 않는다")
    void rejectsSendBeforeConnect() throws Exception {
      double before = counter("yris.realtime.frames.dropped", "reason", "preconnect");
      try (CapturedLogs logs = CapturedLogs.root()) {
        StompTestClient client = open();

        client.sendTo(app(R1, "sync"), null, "{}");

        assertThat(client.await(f -> f.is("ERROR")).command()).isEqualTo("ERROR");
        assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
        assertThat(counter("yris.realtime.frames.dropped", "reason", "preconnect"))
            .isEqualTo(before + 1);
        assertNoConnectionLogs(logs);
      }
    }

    @Test
    @DisplayName(
        "CONNECT 전에 SEND 프레임 1,000개를 이어 붙인 메시지 하나를 보내면 ERROR 하나 뒤 1002로 닫히고 로그는 남지 않으며 preconnect로 한 번 센다")
    void rejectsManyFramesBeforeConnectWithoutLogs() throws Exception {
      double before = counter("yris.realtime.frames.dropped", "reason", "preconnect");
      try (CapturedLogs logs = CapturedLogs.root()) {
        StompTestClient client = open();

        client.sendRaw("SEND\n\n\0".repeat(1000));

        assertThat(client.await(f -> f.is("ERROR")).command()).isEqualTo("ERROR");
        assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
        assertThat(client.count(f -> f.is("ERROR"))).isEqualTo(1);
        assertThat(counter("yris.realtime.frames.dropped", "reason", "preconnect"))
            .isEqualTo(before + 1);
        assertNoConnectionLogs(logs);
      }
    }

    @Test
    @DisplayName("해석할 수 없는 프레임을 보내면 ERROR 뒤 1002로 닫히고 로그는 남지 않으며 parse로 센다")
    void rejectsUnparsableFrameWithoutLogs() throws Exception {
      double before = counter("yris.realtime.frames.dropped", "reason", "parse");
      try (CapturedLogs logs = CapturedLogs.root()) {
        StompTestClient client = open();

        client.sendRaw("GARBAGE\n\n\0");

        assertThat(client.await(f -> f.is("ERROR")).command()).isEqualTo("ERROR");
        assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
        assertThat(counter("yris.realtime.frames.dropped", "reason", "parse"))
            .isEqualTo(before + 1);
        assertNoConnectionLogs(logs);
      }
    }

    @ParameterizedTest(name = "content-length:{0}")
    @ValueSource(strings = {"x", "99999999999"})
    @DisplayName(
        "끝나지 않은 프레임의 content-length가 숫자가 아니거나 int 범위를 넘으면 ERROR 뒤 1002로 닫히고 로그는 남지 않으며 parse로 센다")
    void rejectsUnreadableContentLengthWithoutLogs(String contentLength) throws Exception {
      double before = counter("yris.realtime.frames.dropped", "reason", "parse");
      try (CapturedLogs logs = CapturedLogs.root()) {
        StompTestClient client = open();

        client.sendRaw("SEND\ncontent-length:" + contentLength + "\n\n");

        assertThat(client.await(f -> f.is("ERROR")).command()).isEqualTo("ERROR");
        assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
        assertThat(counter("yris.realtime.frames.dropped", "reason", "parse"))
            .isEqualTo(before + 1);
        assertNoConnectionLogs(logs);
      }
    }

    private static void assertNoConnectionLogs(CapturedLogs logs) {
      assertThat(logs.events())
          .noneMatch(
              e ->
                  e.loggerName().startsWith("com.yris.cowatch")
                      || e.loggerName().startsWith("org.springframework.web.socket")
                      || e.loggerName().startsWith("org.springframework.messaging"));
    }

    private String sendFrameOfBytes(String destination, int totalBytes) {
      String head = "SEND\ndestination:" + destination + "\ncontent-type:application/json\n\n";
      String prefix = "{\"t\":\"";
      String suffix = "\"}";
      int fixed =
          (head + prefix + suffix).getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 1;
      int remaining = totalBytes - fixed;
      StringBuilder body = new StringBuilder();
      while (remaining >= 3) {
        body.append('한');
        remaining -= 3;
      }
      body.append("a".repeat(remaining));
      String frame = head + prefix + body + suffix + "\0";
      assertThat(frame.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(totalBytes);
      return frame;
    }

    @Test
    @DisplayName("SEND 전체 프레임 8,192바이트(한글 포함)는 통과한다")
    void acceptsFrameAtLimit() throws Exception {
      StompTestClient client = connected(U1);
      client.subscribeConfirmed("room", topic(R1, "room"));

      client.sendRaw(sendFrameOfBytes(app(R1, "sync"), 8192));

      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !probe.arrivals.isEmpty());
      assertThat(client.isOpen()).isTrue();
    }

    @Test
    @DisplayName("SEND 전체 프레임 8,193바이트(한글 포함)는 ERROR 뒤 1002로 닫힌다")
    void rejectsFrameOverLimit() throws Exception {
      StompTestClient client = connected(U1);
      client.subscribeConfirmed("room", topic(R1, "room"));

      client.sendRaw(sendFrameOfBytes(app(R1, "sync"), 8193));

      assertThat(client.await(f -> f.is("ERROR")).command()).isEqualTo("ERROR");
      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
    }

    @Test
    @DisplayName("텍스트 9,000자 메시지는 컨테이너 버퍼를 넘어 1009로 닫힌다")
    void closesOversizedTextMessage() throws Exception {
      StompTestClient client = connected(U1);

      client.sendRaw("SEND\ndestination:" + app(R1, "sync") + "\n\n" + "a".repeat(9000) + "\0");

      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1009);
    }
  }

  @Nested
  @DisplayName("핸드셰이크")
  class Handshake {

    @Test
    @DisplayName("permessage-deflate를 청하면 101 응답에 permessage-deflate가 실린다")
    void negotiatesCompression() throws Exception {
      RawHandshake.Response response =
          RawHandshake.upgrade(port, Map.of("Sec-WebSocket-Extensions", "permessage-deflate"));
      try {
        assertThat(response.status()).isEqualTo(101);
        assertThat(response.headers().get("sec-websocket-extensions"))
            .contains("permessage-deflate");
      } finally {
        response.socket().close();
      }
    }

    @Test
    @DisplayName("stub 프로파일은 허용 목록 밖 Origin(https://evil.example)도 101이다")
    void stubAcceptsAnyOrigin() throws Exception {
      RawHandshake.Response response =
          RawHandshake.upgrade(port, Map.of("Origin", "https://evil.example"));
      try {
        assertThat(response.status()).isEqualTo(101);
      } finally {
        response.socket().close();
      }
    }
  }

  @Nested
  @DisplayName("STOMP 메시지 변환기")
  class MessageConverter {

    @Test
    @DisplayName("STOMP JSON 변환기는 컨텍스트의 공통 JSON 매퍼 빈 그 자체를 쓴다(stub)")
    void usesSharedMapper() {
      Object mapper = ReflectionTestUtils.invokeMethod(jsonConverter(), "getJsonMapper");

      assertThat(mapper).isSameAs(jsonMapper);
    }

    @Test
    @DisplayName("STOMP JSON 변환기는 문자열 칸에 숫자가 온 본문을 바꿔 받지 않고 변환 실패로 떨어뜨린다(stub)")
    void rejectsNumberForText() {
      var message =
          MessageBuilder.withPayload("{\"text\":1}".getBytes(StandardCharsets.UTF_8))
              .setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON)
              .build();

      assertThatThrownBy(() -> jsonConverter().fromMessage(message, RealtimeProbes.TypedBody.class))
          .isInstanceOf(MessageConversionException.class);
    }

    private JacksonJsonMessageConverter jsonConverter() {
      return brokerMessageConverter.getConverters().stream()
          .filter(JacksonJsonMessageConverter.class::isInstance)
          .map(JacksonJsonMessageConverter.class::cast)
          .findFirst()
          .orElseThrow();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{\"text\": 1}", "{\"n\": 17.5}", "{\"n\": \"17\"}"})
    @DisplayName("타입 있는 본문 핸들러에 칸 타입이 어긋난 SEND를 보내면 변환에서 떨어져 핸들러가 불리지 않는다")
    void dropsMistypedPayload(String body) throws Exception {
      StompTestClient client = connected(U1);
      client.subscribeConfirmed("room", topic(R1, "room"));

      client.sendTo(app(R1, "room"), "typed-1", body);
      client.sendTo(app(R1, "room"), "typed-2", "{\"text\": \"ok\", \"n\": 17}");

      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !probe.typed.isEmpty());
      assertThat(probe.typed).containsExactly(new RealtimeProbes.TypedBody("ok", 17L));
    }
  }

  @Nested
  @DisplayName("이용 사건")
  class UsageEvents {

    private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");
    private static final String EXTENSION = "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn";

    private StompTestClient openWith(Map<String, String> handshake) throws Exception {
      WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
      handshake.forEach(headers::add);
      StompTestClient client = StompTestClient.open(port, headers);
      clients.add(client);
      return client;
    }

    private StompTestClient.Frame connectWith(StompTestClient client, Map<String, String> extra)
        throws Exception {
      return client.connectWithHeaders("Bearer " + TestTokens.access(U1), "10000,10000", extra);
    }

    private Map<String, Object> onlyConnect(CapturedLogs logs) {
      List<Map<String, Object>> lines =
          logs.events().stream()
              .filter(e -> e.message().equals("cowatch.connect"))
              .map(CapturedLogs.Event::keyValues)
              .toList();
      assertThat(lines).hasSize(1);
      return lines.getFirst();
    }

    @Test
    @DisplayName(
        "확장 Origin·유효 토큰·하트비트·유효 번호면 CONNECTED, 세션 속성 visitorId=UUID, connect는 header·extension")
    void recordsConnect() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = openWith(Map.of("Origin", EXTENSION));

        assertThat(connectWith(client, Map.of("X-Yris-Visitor-Id", VISITOR.toString())).command())
            .isEqualTo("CONNECTED");

        assertThat(sendThroughProbe(client).attributes())
            .containsEntry(ConnectionInfo.VISITOR_ID, VISITOR)
            .containsEntry(ConnectionInfo.USAGE_CLIENT, "extension")
            .doesNotContainKey(ConnectionInfo.OPTED_OUT);
        assertThat(onlyConnect(logs))
            .containsEntry("action", "cowatch")
            .containsEntry("category", "connect")
            .containsEntry("visitor_id", VISITOR.toString())
            .containsEntry("visitor_source", "header")
            .containsEntry("logged_in", true)
            .containsEntry("client", "extension");
        assertThat(logs.events())
            .extracting(CapturedLogs.Event::message)
            .containsExactly("cowatch.connect");
      }
    }

    static Stream<Arguments> missingVisitor() {
      return Stream.of(
          Arguments.of("헤더 없음", Map.of()),
          Arguments.of("형식 위반", Map.of("X-Yris-Visitor-Id", "abc")),
          Arguments.of("소문자 이름", Map.of("x-yris-visitor-id", VISITOR.toString())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("missingVisitor")
    @DisplayName("번호 헤더가 없거나 형식이 틀리거나 이름 철자가 다르면 연결은 성립하고 속성 없이 번호·출처 null로 남는다")
    void recordsWithoutVisitor(String label, Map<String, String> extra) throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = open();

        assertThat(connectWith(client, extra).command()).isEqualTo("CONNECTED");

        assertThat(sendThroughProbe(client).attributes())
            .doesNotContainKeys(
                ConnectionInfo.VISITOR_ID, ConnectionInfo.OPTED_OUT, ConnectionInfo.USAGE_CLIENT);
        assertThat(onlyConnect(logs))
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", null)
            .containsEntry("client", null);
      }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"토큰 없음", "하트비트 0"})
    @DisplayName("거부된 CONNECT는 ERROR 그대로이고 사건 줄이 없다")
    void skipsRejected(String label) throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = openWith(Map.of("Origin", EXTENSION));
        Map<String, String> extra = Map.of("X-Yris-Visitor-Id", VISITOR.toString());

        StompTestClient.Frame frame =
            "토큰 없음".equals(label)
                ? client.connectWithHeaders(null, "10000,10000", extra)
                : client.connectWithHeaders("Bearer " + TestTokens.access(U1), "0,10000", extra);

        assertThat(frame.command()).isEqualTo("ERROR");
        Thread.sleep(QUIET.toMillis());
        assertThat(logs.events()).isEmpty();
      }
    }

    static Stream<Arguments> optOuts() {
      return Stream.of(
          Arguments.of(
              "CONNECT X-Yris-No-Track: 1",
              Map.of(),
              Map.of("X-Yris-No-Track", "1", "X-Yris-Visitor-Id", VISITOR.toString())),
          Arguments.of(
              "핸드셰이크 Sec-GPC: 1",
              Map.of("Sec-GPC", "1"),
              Map.of("X-Yris-Visitor-Id", VISITOR.toString())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("optOuts")
    @DisplayName("기록 거부 연결은 성립하고 visitorId 속성 없이 connect가 번호 없이 opted_out이다")
    void recordsOptOut(String label, Map<String, String> handshake, Map<String, String> extra)
        throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = openWith(handshake);

        assertThat(connectWith(client, extra).command()).isEqualTo("CONNECTED");

        assertThat(sendThroughProbe(client).attributes())
            .doesNotContainKey(ConnectionInfo.VISITOR_ID)
            .containsEntry(ConnectionInfo.OPTED_OUT, true);
        assertThat(onlyConnect(logs))
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", "opted_out");
      }
    }

    @ParameterizedTest(name = "시스템 토큰={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName(
        "FDH-336 케이스 7 — 시스템 계정·회원 토큰 모두 CONNECTED이고 세션 속성 systemAccount가 참·거짓, Principal 이름은 sub다"
            + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
    void marksSystemAccountOnSession(boolean system) throws Exception {
      StompTestClient client = open();
      String token = system ? TestTokens.systemAccess(U1) : TestTokens.access(U1);

      StompTestClient.Frame connected = client.connect("Bearer " + token, "10000,10000", null);

      assertThat(connected.command()).isEqualTo("CONNECTED");
      assertThat(connected.header("user-name")).isEqualTo(U1.toString());
      RealtimeProbes.Arrival arrival = sendThroughProbe(client);
      assertThat(arrival.user()).isEqualTo(U1.toString());
      assertThat(arrival.attributes()).containsEntry(ConnectionInfo.SYSTEM_ACCOUNT, system);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 8② — 시스템 토큰에 CONNECT X-Yris-No-Track: 1이면 기록 거부와 함께 세션 속성 systemAccount는 참이다")
    void keepsSystemAccountUnderOptOut() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = open();

        assertThat(
                client
                    .connectWithHeaders(
                        "Bearer " + TestTokens.systemAccess(U1),
                        "10000,10000",
                        Map.of("X-Yris-No-Track", "1", "X-Yris-Visitor-Id", VISITOR.toString()))
                    .command())
            .isEqualTo("CONNECTED");

        assertThat(sendThroughProbe(client).attributes())
            .containsEntry(ConnectionInfo.OPTED_OUT, true)
            .containsEntry(ConnectionInfo.SYSTEM_ACCOUNT, true)
            .doesNotContainKey(ConnectionInfo.VISITOR_ID);
        assertThat(onlyConnect(logs))
            .containsEntry("visitor_source", "opted_out")
            .containsEntry("system_account", true);
      }
    }

    @Test
    @DisplayName("소문자 x-yris-no-track은 무시되어 번호가 그대로 header로 남는다")
    void ignoresLowercaseNoTrack() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        StompTestClient client = open();

        assertThat(
                connectWith(
                        client,
                        Map.of("x-yris-no-track", "1", "X-Yris-Visitor-Id", VISITOR.toString()))
                    .command())
            .isEqualTo("CONNECTED");

        assertThat(onlyConnect(logs))
            .containsEntry("visitor_id", VISITOR.toString())
            .containsEntry("visitor_source", "header");
      }
    }
  }
}
