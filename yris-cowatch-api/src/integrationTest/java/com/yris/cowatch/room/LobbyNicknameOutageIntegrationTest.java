package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.common.stub.FixedCatalogTestConfiguration;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.RoomRestorer;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 장애 중의 로비 — 해소기가 제한 시간을 넘기면 닉네임 없이 200이다.
 *
 * <p>장애는 해소기에 30초 차단을 남기므로 다른 닉네임 테스트와 컨텍스트를 나눈다(가짜 core 주소가 달라 컨텍스트가 따로 뜬다). 방의 작품(A1)은 가짜 작품
 * 조회({@link FixedCatalogTestConfiguration})로 준다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(FixedCatalogTestConfiguration.class)
class LobbyNicknameOutageIntegrationTest {

  /** 가짜 core — 답하기 전에 읽기 제한 시간보다 오래 잔다. */
  private static final HttpServer CORE = slowCore();

  @Autowired MockMvcTester mvc;
  @Autowired StringRedisTemplate redis;
  @Autowired JdbcClient jdbc;
  @Autowired RoomRowRepository rows;
  @Autowired RoomRestorer restorer;
  @Autowired DatabaseCleaner databaseCleaner;

  @DynamicPropertySource
  static void coreAddress(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.core.internal-base-url", () -> "http://127.0.0.1:" + CORE.getAddress().getPort());
  }

  @Test
  @DisplayName("core가 제한 시간을 넘기면 방장 닉네임·코드를 null로 두고 200이다")
  void respondsWithoutNicknames() {
    databaseCleaner.clear();
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    UUID host = UUID.randomUUID();
    LobbySeeds.seed(jdbc, rows, restorer, LobbySeeds.a1("방").hostedBy(host));

    MvcTestResult result = mvc.get().uri("/v1/visitors/rooms").exchange();

    assertThat(result).hasStatusOk();
    JsonNode hostNode =
        JsonMapper.builder()
            .build()
            .readTree(result.getResponse().getContentAsByteArray())
            .get("items")
            .get(0)
            .get("host");
    assertThat(hostNode.get("userId").asString()).isEqualTo(host.toString());
    assertThat(hostNode.get("nickname").isNull()).isTrue();
    assertThat(hostNode.get("nicknameCode").isNull()).isTrue();
  }

  private static HttpServer slowCore() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/v1/internal/users/profiles",
          exchange -> {
            try {
              Thread.sleep(1_000);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
