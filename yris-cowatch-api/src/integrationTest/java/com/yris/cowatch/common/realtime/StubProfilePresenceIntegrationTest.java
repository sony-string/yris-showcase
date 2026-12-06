package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.presence.service.EmptyRoomCloser;
import com.yris.cowatch.presence.service.EmptyRoomHandler;
import com.yris.cowatch.presence.service.TimerSweeper;
import com.yris.cowatch.testsupport.TestTokens;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대체 프로파일의 접속 상태 — 대역 없이 실제 WebSocket·실제 세션 수명 훅·실제 빈 방 처리기로 돈다. 접속 상태에는 대체 전용 분기가 없다 — 고정 방도 비면
 * 운영과 같이 끝난다.
 *
 * <p>통합 테스트 설정이 스윕 스케줄을 끄므로 60초 경과는 빈 방 원소 점수를 지난 시각으로 옮겨 흉내 내고 스윕을 직접 부른다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class StubProfilePresenceIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String R1 = StubFixtures.R1;

  @LocalServerPort int port;
  @Autowired StringRedisTemplate redis;
  @Autowired MeterRegistry meters;
  @Autowired TimerSweeper sweeper;
  @Autowired EmptyRoomHandler emptyRooms;
  @Autowired SocketTable sockets;
  @Autowired JdbcClient jdbc;

  private final List<StompTestClient> clients = new ArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void reset() throws Exception {
    HttpResponse<String> reset =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/stub/reset"))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(reset.statusCode()).isEqualTo(200);
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  @AfterEach
  void closeClients() {
    clients.forEach(StompTestClient::close);
    clients.clear();
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);
  }

  private StompTestClient joined(UUID userId) throws Exception {
    StompTestClient client = StompTestClient.open(port);
    clients.add(client);
    assertThat(client.connect(TestTokens.access(userId)).command()).isEqualTo("CONNECTED");
    for (String domain : List.of("room", "sync", "chat")) {
      client.subscribeConfirmed(domain, "/topic/rooms/" + R1 + "/" + domain);
    }
    return client;
  }

  private static boolean viewerCountJoining(StompTestClient.Frame frame, UUID userId) {
    if (!"MESSAGE".equals(frame.command())) {
      return false;
    }
    JsonNode body = JSON.readTree(frame.body());
    if (!"room.viewer-count".equals(body.path("type").asString())) {
      return false;
    }
    for (JsonNode member : body.path("payload").path("joined")) {
      if (userId.toString().equals(member.path("userId").asString())) {
        return true;
      }
    }
    return false;
  }

  private double counter(String name, String... tags) {
    Counter counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName(
      "실제 연결의 방 구독이 room.viewer-count를 방 토픽으로 보내고, 모두 나간 뒤 빈 방 마감이 지나면 고정 방도 EMPTY_TIMEOUT으로 끝난다")
  void publishesAndEndsEmptyFixedRoom() throws Exception {
    StompTestClient u2 = joined(StubFixtures.U2);
    // U2의 첫 발행이 끝난 뒤 2초 잠금 만료를 흉내 내 둘째 사람의 변화가 바로 나가게 한다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                Boolean.TRUE.equals(
                    redis
                        .opsForSet()
                        .isMember(
                            "cowatch:presence:room:" + R1 + ":published",
                            StubFixtures.U2.toString())));
    redis.delete("cowatch:presence:room:" + R1 + ":viewer-count-lock");

    joined(StubFixtures.U3);

    StompTestClient.Frame frame = u2.await(f -> viewerCountJoining(f, StubFixtures.U3));
    assertThat(JSON.readTree(frame.body()).path("payload").path("viewerCount").asLong())
        .isEqualTo(2);

    clients.forEach(StompTestClient::close);
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                redis.opsForZSet().score(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1))
                    != null);
    long passed = System.currentTimeMillis() - 1;
    redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1), passed);
    double before = counter("yris.presence.timer.fired", "type", "empty", "result", "ended");

    sweeper.sweepOnce();

    assertThat(emptyRooms).isInstanceOf(EmptyRoomCloser.class);
    assertThat(counter("yris.presence.timer.fired", "type", "empty", "result", "ended"))
        .isEqualTo(before + 1);
    assertThat(redis.opsForZSet().score(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1)))
        .isNull();
    assertThat(
            jdbc.sql("SELECT status, end_reason FROM room WHERE room_uid = :uid")
                .param("uid", StubFixtures.R1_UID)
                .query((rs, n) -> rs.getString("status") + "/" + rs.getString("end_reason"))
                .single())
        .isEqualTo("ENDED/EMPTY_TIMEOUT");
  }
}
