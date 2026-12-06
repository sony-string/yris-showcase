package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestDirectory;
import com.yris.cowatch.common.stub.FixedCatalogTestConfiguration;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.SummaryPatch;
import com.yris.cowatch.room.service.RoomRestorer;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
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
 * 로비 방장 닉네임 — 기본 프로파일의 core 해소기가 가짜 core를 부르는 횟수·묻는 사용자를 센다.
 *
 * <p>대체 구현의 고정 해소기는 core를 부르지 않으므로 기본 프로파일로 뜬다. 방의 작품(A1)은 가짜 작품 조회({@link
 * FixedCatalogTestConfiguration})로 준다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(FixedCatalogTestConfiguration.class)
class LobbyNicknameIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** 가짜 core — 물은 사용자마다 닉네임을 돌려주고, 부를 때마다 물은 ID 목록을 적는다. */
  private static final List<List<String>> CORE_REQUESTS = new CopyOnWriteArrayList<>();

  private static final HttpServer CORE = namingCore();

  @Autowired MockMvcTester mvc;
  @Autowired StringRedisTemplate redis;
  @Autowired JdbcClient jdbc;
  @Autowired RoomRowRepository rows;
  @Autowired RoomRestorer restorer;
  @Autowired RoomRedisRepository roomRedis;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired DisplayNameResolver names;
  @Autowired GuestDirectory guestDirectory;

  @DynamicPropertySource
  static void coreAddress(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.core.internal-base-url", () -> "http://127.0.0.1:" + CORE.getAddress().getPort());
  }

  @BeforeEach
  void reset() {
    // 가짜 core를 운영 한도(읽기 200ms·전체 300ms)로 부른다 — 첫 호출의 HTTP 클라이언트 초기화가 판정 구간에 들지 않게 한 번 데운다.
    names.resolve(Set.of(UUID.randomUUID()));
    databaseCleaner.clear();
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    CORE_REQUESTS.clear();
  }

  private String seed(LobbySeeds.Seed seed) {
    return LobbySeeds.seed(jdbc, rows, restorer, seed);
  }

  private MvcTestResult lobby() {
    return mvc.get().uri("/v1/visitors/rooms").exchange();
  }

  @Test
  @DisplayName("방장이 서로 다른 24방 페이지는 core를 한 번 부르고, 10분 안에 다시 부르면 core를 부르지 않는다")
  void resolvesPageHostsOnce() {
    List<UUID> hosts = new ArrayList<>();
    for (int i = 0; i < 24; i++) {
      UUID host = UUID.randomUUID();
      hosts.add(host);
      seed(LobbySeeds.a1("방 " + i).hostedBy(host));
    }

    MvcTestResult first = lobby();

    assertThat(first).hasStatusOk();
    assertThat(CORE_REQUESTS).hasSize(1);
    assertThat(CORE_REQUESTS.getFirst())
        .containsExactlyInAnyOrderElementsOf(hosts.stream().map(UUID::toString).toList());
    for (JsonNode item : JSON.readTree(first.getResponse().getContentAsByteArray()).get("items")) {
      assertThat(item.get("host").get("nickname").asString()).startsWith("닉");
    }

    assertThat(lobby()).hasStatusOk();
    assertThat(CORE_REQUESTS).hasSize(1);
  }

  @Test
  @DisplayName("캐시에 없는 방장만 core에 묻는다")
  void asksOnlyUncachedHosts() {
    UUID known = UUID.randomUUID();
    seed(LobbySeeds.a1("아는 방장").hostedBy(known));
    lobby();
    UUID fresh = UUID.randomUUID();
    seed(LobbySeeds.a1("새 방장").hostedBy(fresh));

    lobby();

    assertThat(CORE_REQUESTS).hasSize(2);
    assertThat(CORE_REQUESTS.get(1)).containsExactly(fresh.toString());
  }

  @Test
  @DisplayName("한 방장이 위임받은 방까지 여러 방을 맡아도 core에는 한 번만 묻는다")
  void dedupesHosts() {
    for (int i = 0; i < 2; i++) {
      seed(LobbySeeds.a1("민우 방 " + i).hostedBy(StubFixtures.U1));
    }
    String delegated = seed(LobbySeeds.a1("넘겨받은 방").hostedBy(StubFixtures.U2));
    redis
        .opsForHash()
        .put("cowatch:room:room:" + delegated + ":info", "hostId", StubFixtures.U1.toString());
    assertThat(roomRedis.patchSummaryHost(delegated)).isEqualTo(SummaryPatch.PATCHED);

    lobby();

    assertThat(CORE_REQUESTS).hasSize(1);
    assertThat(CORE_REQUESTS.getFirst()).containsExactly(StubFixtures.U1.toString());
  }

  private static HttpServer namingCore() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/v1/internal/users/profiles",
          exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String ids =
                URLDecoder.decode(query.substring("ids=".length()), StandardCharsets.UTF_8);
            List<String> asked = Arrays.asList(ids.split(","));
            CORE_REQUESTS.add(List.copyOf(asked));
            String items =
                asked.stream()
                    .map(
                        id ->
                            "{\"userId\":\"%s\",\"nickname\":\"닉%s\",\"nicknameCode\":\"000001\"}"
                                .formatted(id, id.substring(0, 4)))
                    .collect(Collectors.joining(","));
            byte[] body = ("{\"items\":[" + items + "]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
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

  @Test
  @DisplayName("비회원이 방장인 방은 비회원 명부의 이름·식별 코드를 싣고 core에 그 번호를 묻지 않는다")
  void resolvesGuestHostFromDirectory() {
    UUID guest = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
    guestDirectory.remember(
        new com.yris.cowatch.common.profile.DisplayName(guest, "졸린고양이", "004213"));
    seed(LobbySeeds.a1("비회원 방").hostedBy(guest));

    MvcTestResult result = lobby();

    assertThat(result).hasStatusOk();
    JsonNode host =
        JSON.readTree(result.getResponse().getContentAsByteArray()).get("items").get(0).get("host");
    assertThat(host.get("userId").asString()).isEqualTo(guest.toString());
    assertThat(host.get("nickname").asString()).isEqualTo("졸린고양이");
    assertThat(host.get("nicknameCode").asString()).isEqualTo("004213");
    assertThat(CORE_REQUESTS).isEmpty();
  }
}
