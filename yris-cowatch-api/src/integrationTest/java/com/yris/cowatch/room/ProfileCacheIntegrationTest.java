package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.profile.CoreDisplayNameResolver;
import com.yris.cowatch.common.profile.CoreProperties;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * 해석할 수 없는 닉네임 캐시 값 — 깨진 값 하나로 방 단건 조회가 500이 되지 않고, core에서 다시 받아 덮어쓴다.
 *
 * <p>대체 구현 프로파일은 고정 닉네임 해소기를 쓰므로, 이 테스트만 실제 해소기를 가짜 core(로컬 HTTP 서버) 앞에 세워 우선 빈으로 둔다.
 */
@Import(ProfileCacheIntegrationTest.CoreResolverConfig.class)
class ProfileCacheIntegrationTest extends RoomIntegrationTestSupport {

  private static final String CORE_NICKNAME = "코어닉";
  private static final List<URI> CORE_REQUESTS = new CopyOnWriteArrayList<>();
  private static final HttpServer CORE = fakeCore();

  @TestConfiguration
  static class CoreResolverConfig {

    @Bean
    @Primary
    DisplayNameResolver coreDisplayNameResolver(
        StringRedisTemplate redis, JsonMapper jsonMapper, Clock clock) {
      return new CoreDisplayNameResolver(
          redis,
          jsonMapper,
          clock,
          new CoreProperties("http://127.0.0.1:" + CORE.getAddress().getPort()));
    }
  }

  /** 물은 사용자마다 같은 닉네임을 돌려준다. */
  private static HttpServer fakeCore() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            CORE_REQUESTS.add(exchange.getRequestURI());
            String ids = exchange.getRequestURI().getQuery().substring("ids=".length());
            StringBuilder items = new StringBuilder();
            for (String id : ids.split(",")) {
              if (!items.isEmpty()) {
                items.append(',');
              }
              items.append(
                  "{\"userId\":\"%s\",\"nickname\":\"%s\",\"nicknameCode\":\"000001\"}"
                      .formatted(id, CORE_NICKNAME));
            }
            byte[] body = ("{\"items\":[" + items + "]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            }
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @AfterAll
  static void stopCore() {
    CORE.stop(0);
  }

  @Autowired DisplayNameResolver names;
  @Autowired GuestRoomNames roomNames;

  @BeforeEach
  void clearCoreRequests() {
    // 가짜 core를 운영 한도(읽기 200ms·전체 300ms)로 부른다 — 첫 호출의 HTTP 클라이언트 초기화가 판정 구간에 들지 않게 한 번 데운다.
    names.resolve(Set.of(UUID.randomUUID()));
    CORE_REQUESTS.clear();
  }

  @Test
  @DisplayName("R1 방장의 캐시 값이 JSON이 아니어도 R1 단건은 200이고, core에 한 번 물어 방장 닉네임을 채우며 캐시 값을 1시간 보관으로 덮어쓴다")
  void servesRoomWithBrokenHostCache() {
    String key = "cowatch:profile:" + U1;
    redis.opsForValue().set(key, "{broken", Duration.ofMinutes(30));

    try (CapturedLogs logs = CapturedLogs.of(CoreDisplayNameResolver.class)) {
      MvcTestResult result = get(U1, R1);

      assertThat(result).hasStatusOk();
      assertThat(json(result).get("host").get("nickname").asString()).isEqualTo(CORE_NICKNAME);
      assertThat(logs.warnings())
          .singleElement()
          .asString()
          .contains("count=1")
          .doesNotContain(U1.toString());
    }
    assertThat(CORE_REQUESTS).hasSize(1);
    assertThat(JSON.readValue(redis.opsForValue().get(key), Map.class))
        .containsEntry("displayName", Map.of("nickname", CORE_NICKNAME, "nicknameCode", "000001"));
    assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(3590L, 3600L);
  }

  @Test
  @DisplayName("비회원의 방 안 이름은 그 방 이름에서, 방 밖 이름은 비회원 명부에서 풀고 core에 그 번호를 묻지 않는다")
  void resolvesGuestWithoutCore() {
    UUID guest = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", R1)
                .header(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + TestTokens.guestAccess(guest, "졸린고양이", "004213")))
        .hasStatusOk();
    CORE_REQUESTS.clear();

    com.yris.cowatch.common.profile.DisplayName inRoom =
        names.resolve(R1, Set.of(guest)).get(guest);
    com.yris.cowatch.common.profile.DisplayName outside = names.resolve(Set.of(guest)).get(guest);

    assertThat(inRoom).isEqualTo(roomNames.names(R1, List.of(guest)).get(guest));
    assertThat(inRoom.nickname()).isNotEqualTo("졸린고양이");
    assertThat(outside)
        .isEqualTo(new com.yris.cowatch.common.profile.DisplayName(guest, "졸린고양이", "004213"));
    assertThat(CORE_REQUESTS).noneMatch(uri -> uri.getQuery().contains(guest.toString()));
    assertThat(redis.hasKey("cowatch:profile:" + guest)).isFalse();
  }
}
