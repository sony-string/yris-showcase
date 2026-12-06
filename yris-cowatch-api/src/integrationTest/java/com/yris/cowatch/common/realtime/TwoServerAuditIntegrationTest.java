package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 서버 두 대 — 서버 간 제어 전달이 없어도(로컬 발행자) 감사가 다른 서버의 강퇴를 한 주기 안에 거둔다. 감사 주기 500ms. */
class TwoServerAuditIntegrationTest {

  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> post(int port, String path, String json) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  @DisplayName(
      "서버 B에서 R1을 구독한 U2를 서버 A에서 강퇴하면 B의 감사가 한 주기 안에 you-were-kicked를 보내고 그 구독만 거두며 연결은 남는다")
  void convergesKickAcrossServers() throws Exception {
    try (ConfigurableApplicationContext serverA =
            TwoServers.start("yris.realtime.audit.period=500ms");
        ConfigurableApplicationContext serverB =
            TwoServers.start("yris.realtime.audit.period=500ms")) {
      serverA
          .getBean(StringRedisTemplate.class)
          .execute(
              (RedisCallback<Object>)
                  connection -> {
                    connection.serverCommands().flushAll();
                    return null;
                  });
      assertThat(post(TwoServers.port(serverA), "/stub/reset", "").statusCode()).isEqualTo(200);
      try (StompTestClient u2 = StompTestClient.open(TwoServers.port(serverB))) {
        assertThat(u2.connect(TestTokens.access(U2)).command()).isEqualTo("CONNECTED");
        u2.subscribeConfirmed("notices", Destinations.USER_ROOM);
        u2.subscribeConfirmed("r1", "/topic/rooms/" + R1 + "/room");

        assertThat(
                post(
                        TwoServers.port(serverA),
                        "/stub/rooms/" + R1 + "/kick",
                        "{\"userId\":\"" + U2 + "\"}")
                    .statusCode())
            .isEqualTo(200);
        long kickedAt = System.nanoTime();

        u2.await(roomNotice("you-were-kicked"), Duration.ofSeconds(3));
        assertThat((System.nanoTime() - kickedAt) / 1_000_000).isLessThanOrEqualTo(1000L);
        assertThat(serverB.getBean(LocalSessionRegistry.class).connectionsInRoom(R1)).isEmpty();
        assertThat(u2.isOpen()).isTrue();
      }
    }
  }
}
