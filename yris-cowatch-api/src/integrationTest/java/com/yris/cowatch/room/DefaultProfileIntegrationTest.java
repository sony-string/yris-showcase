package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.LocalControlPublisher;
import com.yris.cowatch.common.event.LocalRoomEventBus;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.event.SessionControlImpl;
import com.yris.cowatch.common.event.rabbit.RabbitControlPublisher;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.event.rabbit.RabbitRoomEventBus;
import com.yris.cowatch.common.profile.CoreDisplayNameResolver;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.realtime.LocalRoomBinding;
import com.yris.cowatch.common.realtime.RoomBinding;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.stub.FixedCatalogTestConfiguration;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomAccessImpl;
import com.yris.cowatch.room.service.StubRoomFixtures;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기본 프로파일(qa·prod와 같은 빈 구성) 기동 — 방 담당 기본 빈이 제대로 배선되고 대체 구현이 뜨지 않는지 본다. 대역 없이 혼자 뜬다.
 *
 * <p>방을 만들 작품(A1)이 있어야 해서 가짜 작품 조회만 {@link FixedCatalogTestConfiguration}으로 가져온다. 작품 조회의 기본 빈 구성은
 * 작품 조회 통합 테스트가 본다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(FixedCatalogTestConfiguration.class)
class DefaultProfileIntegrationTest {

  /** 가짜 core 내부 API — 늘 빈 목록으로 답한다(물은 사용자가 모두 없다). */
  private static final HttpServer CORE = emptyCore();

  private static final AtomicInteger CORE_CALLS = new AtomicInteger();

  @DynamicPropertySource
  static void coreAddress(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.core.internal-base-url", () -> "http://127.0.0.1:" + CORE.getAddress().getPort());
  }

  @MockitoSpyBean KickService kicks;
  @Autowired ApplicationContext context;
  @Autowired MockMvcTester mvc;

  @Test
  @DisplayName("실제 방 접근 권한·core 닉네임 해소기·서버 간 브리지(방송·제어 발행·방 바인딩)·구독 회수 구현으로 뜨고 대체 구현 빈은 없다")
  void wiresProductionBeans() {
    assertThat(context.getBean(RoomAccess.class)).isInstanceOf(RoomAccessImpl.class);
    assertThat(context.getBean(DisplayNameResolver.class))
        .isInstanceOf(CoreDisplayNameResolver.class);
    assertThat(context.getBean(RoomEventBus.class)).isInstanceOf(RabbitRoomEventBus.class);
    assertThat(context.getBean(ControlPublisher.class)).isInstanceOf(RabbitControlPublisher.class);
    assertThat(context.getBean(RoomBinding.class)).isInstanceOf(RabbitRoomBinding.class);
    assertThat(context.getBean(SessionControl.class)).isInstanceOf(SessionControlImpl.class);
    assertThat(context.getBeanNamesForType(LocalRoomEventBus.class)).isEmpty();
    assertThat(context.getBeanNamesForType(LocalControlPublisher.class)).isEmpty();
    assertThat(context.getBeanNamesForType(LocalRoomBinding.class)).isEmpty();
    assertThat(context.getBeanNamesForType(StubRoomFixtures.class)).isEmpty();
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "POST, /stub/tokens",
    "POST, /stub/reset",
    "POST, /stub/rooms/r_00000000000070008000000000000101/end",
    "POST, /stub/rooms/r_00000000000070008000000000000101/host",
    "POST, /stub/rooms/r_00000000000070008000000000000101/kick",
    "GET, /stub/chat-test/"
  })
  @DisplayName("대체 구현의 조작 입구와 채팅 테스트 페이지는 404다")
  void hidesStubEndpoints(String method, String path) {
    MockMvcTester.MockMvcRequestBuilder request =
        "GET".equals(method) ? mvc.get().uri(path) : mvc.post().uri(path);
    assertThat(request.contentType(MediaType.APPLICATION_JSON).content("{}"))
        .hasStatus(HttpStatus.NOT_FOUND);
    verifyNoInteractions(kicks);
  }

  @Test
  @DisplayName("어느 핸들러 매핑에도 /stub으로 시작하는 경로가 없다")
  void registersNoStubPaths() {
    List<String> patterns = new ArrayList<>();
    context
        .getBeansOfType(RequestMappingHandlerMapping.class)
        .values()
        .forEach(
            mapping ->
                mapping.getHandlerMethods().keySet().stream()
                    .flatMap(info -> info.getPatternValues().stream())
                    .forEach(patterns::add));
    context
        .getBeansOfType(AbstractUrlHandlerMapping.class)
        .values()
        .forEach(mapping -> patterns.addAll(mapping.getHandlerMap().keySet()));

    assertThat(patterns).contains("/v1/rooms").noneMatch(pattern -> pattern.startsWith("/stub"));
  }

  @Test
  @DisplayName("core 응답에 방장이 없으면 방장 닉네임·코드를 null로 두고 200이다")
  void nullsHostMissingFromCore() {
    int callsBefore = CORE_CALLS.get();
    UUID user = UUID.randomUUID();
    MvcTestResult result =
        mvc.post()
            .uri("/v1/rooms")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"title": "기본 프로파일", "visibility": "PUBLIC", "cowatchTitleId": 17,
                 "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
                """)
            .exchange();

    assertThat(result).hasStatusOk();
    JsonNode host =
        JsonMapper.builder()
            .build()
            .readTree(result.getResponse().getContentAsByteArray())
            .get("host");
    assertThat(host.get("userId").asString()).isEqualTo(user.toString());
    assertThat(host.get("nickname").isNull()).isTrue();
    assertThat(host.get("nicknameCode").isNull()).isTrue();
    assertThat(CORE_CALLS.get()).isGreaterThan(callsBefore);
  }

  @Test
  @DisplayName("강퇴도 구독 회수 구현과 배선돼 200이다")
  void kicksWithSessionControl() {
    UUID host = UUID.randomUUID();
    UUID guest = UUID.randomUUID();
    MvcTestResult created =
        mvc.post()
            .uri("/v1/rooms")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(host))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"title": "기본 프로파일 강퇴", "visibility": "PUBLIC", "cowatchTitleId": 17,
                 "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
                """)
            .exchange();
    String roomId =
        JsonMapper.builder()
            .build()
            .readTree(created.getResponse().getContentAsByteArray())
            .get("roomId")
            .asString();
    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", roomId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(guest))
                .exchange())
        .hasStatusOk();

    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/kick", roomId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(host))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\": \"" + guest + "\"}")
                .exchange())
        .hasStatusOk();
    assertThat(context.getBean(SessionControl.class)).isInstanceOf(SessionControlImpl.class);
  }

  private static HttpServer emptyCore() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/v1/internal/users/profiles",
          exchange -> {
            CORE_CALLS.incrementAndGet();
            byte[] body = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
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
}
