package com.yris.cowatch.discord;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.JWTClaimsSet;
import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.discord.repository.DiscordRedisRepository;
import com.yris.cowatch.discord.service.DiscordEventClient;
import com.yris.cowatch.discord.service.DiscordEventJob;
import com.yris.cowatch.discord.service.DiscordProperties;
import com.yris.cowatch.discord.service.DiscordSettings;
import com.yris.cowatch.presence.MutableClock;
import com.yris.cowatch.schedule.service.ScheduleDiscordEvents;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드 편성 이벤트 전 구간 — 실제 편성 표·설정 행(V22)·작품 조회({@code stub} 가짜 작품 A1)·Redis 잠금 위에서 맞추기 회차를 직접 부르고,
 * 디스코드는 로컬 HTTP 서버가 받는다. 공개 조회 {@code GET /v1/discord}도 본다. 표시 이름의 {@code FDH-404 케이스 n}은 {@code
 * yris-docs/story/fdh-404-디스코드-편성-알림/fdh-404-디스코드-편성-알림/spec.md} §4 케이스 표 번호이고, {@code FDH-409 케이스
 * n}은 {@code yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 *
 * <p>컨텍스트의 맞추기 작업은 토큰이 비어 뜨지 않는다. 회차는 이 테스트가 스텁 서버 주소로 만든 작업 인스턴스가 돈다. 편성 행은 표에 바로 넣는다(운영 편성과 같은
 * 길). 테스트마다 잠금 키를 지우고, 바꾼 설정 행은 끝에서 되돌린다.
 */
@PostgresSpringBootTest
@ActiveProfiles("stub")
@AutoConfigureMockMvc
class DiscordEventIntegrationTest {

  /** 2026-10-28(수) 12:10 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T03:10:00Z");

  private static final long A1_EP1 = StubFixtures.A1_EPISODES.get(0);
  private static final long A1_EP2 = StubFixtures.A1_EPISODES.get(1);

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private CatalogStubSeeder catalogSeeder;
  @Autowired private MutableClock clock;
  @Autowired private StringRedisTemplate redis;
  @Autowired private DiscordSettings settings;
  @Autowired private ScheduleDiscordEvents slots;
  @Autowired private CatalogClient catalog;
  @Autowired private DiscordRedisRepository lock;
  @Autowired private JsonMapper jsonMapper;

  private HttpServer server;
  private final List<String> received = new CopyOnWriteArrayList<>();

  /** 받은 POST 몸통 — 받은 순서. */
  private final List<String> postBodies = new CopyOnWriteArrayList<>();

  private final AtomicInteger nextEventId = new AtomicInteger(1);
  private DiscordEventClient client;

  @TestConfiguration
  static class Clocks {

    @Bean
    @Primary
    MutableClock discordClock() {
      return new MutableClock(NOW);
    }
  }

  @BeforeEach
  void setUp() throws IOException {
    clock.set(NOW);
    databaseCleaner.clear();
    catalogSeeder.seed();
    redis.delete(DiscordRedisRepository.EVENTS_LOCK);
    switchOn(true);

    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String requestBody =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
          if ("POST".equals(exchange.getRequestMethod())) {
            postBodies.add(requestBody);
            byte[] response =
                ("{\"id\":\"e" + nextEventId.getAndIncrement() + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
          } else {
            exchange.sendResponseHeaders(204, -1);
          }
          exchange.close();
        });
    server.start();
    client = new DiscordEventClient(properties(), "https://yris.live", jsonMapper);
  }

  @AfterEach
  void tearDown() {
    client.shutdown();
    server.stop(0);
    redis.delete(DiscordRedisRepository.EVENTS_LOCK);
    jdbc.sql("UPDATE discord_config SET invite_url = NULL, events_enabled = false WHERE id = 1")
        .update();
  }

  private DiscordProperties properties() {
    return new DiscordProperties(
        "test-bot-token",
        "42",
        null,
        Duration.ofMinutes(1),
        Duration.ofMinutes(1),
        "http://127.0.0.1:" + server.getAddress().getPort());
  }

  private DiscordEventJob job() {
    return new DiscordEventJob(settings, slots, catalog, client, lock, properties(), clock);
  }

  /** 회차 하나 — 앞 회차가 남긴 잠금(수명 = 주기)을 지운 뒤 돈다. */
  private void round() {
    redis.delete(DiscordRedisRepository.EVENTS_LOCK);
    assertThat(job().runOnce()).isTrue();
  }

  private void switchOn(boolean enabled) {
    jdbc.sql("UPDATE discord_config SET events_enabled = ? WHERE id = 1").param(enabled).update();
  }

  /** A1 1~2화 편성을 표에 바로 넣는다. 주 시작 값은 DB 제약과 같은 식으로 채운다. OTT 칸은 빼고 넣는다(V28 기본값 NETFLIX). */
  private UUID insertSlot(String startsAt, UUID scheduledBy) {
    return insertSlot(startsAt, scheduledBy, null);
  }

  /**
   * @param provider OTT 칸 값. null이면 칸을 빼고 넣는다(칸을 모르는 옛 admin-api와 같은 길)
   */
  private UUID insertSlot(String startsAt, UUID scheduledBy, String provider) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                       start_cowatch_episode_id, end_cowatch_episode_id, scheduled_by%s)
            VALUES (:id,
                    date_trunc('week', CAST(:startsAt AS timestamptz) AT TIME ZONE 'Asia/Seoul')
                        AT TIME ZONE 'Asia/Seoul',
                    CAST(:startsAt AS timestamptz),
                    CAST(:startsAt AS timestamptz) + interval '90 minutes',
                    :title, :start, :end, :scheduledBy%s)
            """
                .formatted(
                    provider == null ? "" : ", provider", provider == null ? "" : ", :provider"))
        .param("id", id)
        .param("startsAt", startsAt)
        .param("title", StubFixtures.A1)
        .param("start", A1_EP1)
        .param("end", A1_EP2)
        .param("scheduledBy", scheduledBy)
        .param("provider", provider)
        .update();
    return id;
  }

  /** 행의 이벤트 ID — 비었으면 빈 문자열. */
  private String eventIdOf(UUID slotId) {
    return jdbc.sql("SELECT coalesce(discord_event_id, '') FROM schedule_slot WHERE id = ?")
        .param(slotId)
        .query(String.class)
        .single();
  }

  private List<String> posts() {
    return received.stream().filter(r -> r.startsWith("POST ")).toList();
  }

  /** 받은 이벤트 만들기 POST의 {@code name} — 받은 순서. */
  private List<String> postedNames() {
    return postBodies.stream().map(b -> jsonMapper.readTree(b).get("name").asString()).toList();
  }

  private List<String> deletes() {
    return received.stream().filter(r -> r.startsWith("DELETE ")).toList();
  }

  @Test
  @DisplayName("FDH-404 케이스 1·2·3 — 회원·운영 편성이 시작 순으로 하나씩 만들어져 행에 id가 적히고, 다음 회차는 POST 0회")
  void createsOncePerSlot() {
    UUID member = insertSlot("2026-10-28T21:00:00+09:00", StubFixtures.U1);
    UUID operator = insertSlot("2026-10-28T19:00:00+09:00", null);

    round();

    assertThat(posts())
        .containsExactly("POST /guilds/42/scheduled-events", "POST /guilds/42/scheduled-events");
    assertThat(eventIdOf(operator)).isEqualTo("e1");
    assertThat(eventIdOf(member)).isEqualTo("e2");

    round();

    assertThat(posts()).hasSize(2);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 77·#66 — 이벤트 이름에 편성 행의 OTT 이름이 들어간다(TVING 행은 TVING, OTT 칸 없이 넣은 행은 넷플릭스,"
          + " COUPANG_PLAY 행은 쿠팡플레이)")
  void namesCarrySlotOtt() {
    insertSlot("2026-10-28T19:00:00+09:00", null, "TVING");
    insertSlot("2026-10-28T21:00:00+09:00", StubFixtures.U1);
    insertSlot("2026-10-28T23:00:00+09:00", null, "COUPANG_PLAY");

    round();

    assertThat(postedNames())
        .containsExactly(
            "진격의 거인 2기 1~2화 · TVING 같이보기",
            "진격의 거인 2기 1~2화 · 넷플릭스 같이보기",
            "진격의 거인 2기 1~2화 · 쿠팡플레이 같이보기");
  }

  @Test
  @DisplayName("FDH-404 케이스 4 — 시작이 지금 + 30초인 편성·이미 시작한 편성은 만들지 않는다")
  void skipsSoonAndStarted() {
    clock.set(Instant.parse("2026-10-28T11:59:30Z"));
    UUID soon = insertSlot("2026-10-28T21:00:00+09:00", null);
    UUID started = insertSlot("2026-10-28T19:00:00+09:00", null);
    UUID later = insertSlot("2026-10-28T23:00:00+09:00", null);

    round();

    assertThat(posts()).hasSize(1);
    assertThat(eventIdOf(soon)).isEmpty();
    assertThat(eventIdOf(started)).isEmpty();
    assertThat(eventIdOf(later)).isEqualTo("e1");
  }

  @Test
  @DisplayName("FDH-404 케이스 5 — 스위치가 꺼져 있으면 새 편성도 POST 0회")
  void offCreatesNothing() {
    switchOn(false);
    UUID slot = insertSlot("2026-10-28T21:00:00+09:00", null);

    round();

    assertThat(received).isEmpty();
    assertThat(eventIdOf(slot)).isEmpty();
  }

  @Test
  @DisplayName("FDH-404 케이스 6 — 회원 API 취소·어드민 직접 UPDATE 취소 모두 DELETE 1회씩, 행의 이벤트 ID를 비운다")
  void deletesCancelled() {
    UUID member = insertSlot("2026-10-28T21:00:00+09:00", StubFixtures.U1);
    UUID operator = insertSlot("2026-10-28T23:00:00+09:00", null);
    round();
    String memberEvent = eventIdOf(member);
    String operatorEvent = eventIdOf(operator);

    MvcTestResult cancelled =
        mvc.delete()
            .uri("/v1/schedule/slots/{slotId}", member)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(StubFixtures.U1))
            .exchange();
    assertThat(cancelled.getResponse().getStatus()).isBetween(200, 299);
    jdbc.sql("UPDATE schedule_slot SET cancelled_at = now(), updated_at = now() WHERE id = ?")
        .param(operator)
        .update();

    round();

    assertThat(deletes())
        .containsExactlyInAnyOrder(
            "DELETE /guilds/42/scheduled-events/" + memberEvent,
            "DELETE /guilds/42/scheduled-events/" + operatorEvent);
    assertThat(eventIdOf(member)).isEmpty();
    assertThat(eventIdOf(operator)).isEmpty();
    assertThat(posts()).hasSize(2);
  }

  @Test
  @DisplayName("FDH-404 케이스 7 — 스위치를 끈 채 취소해도 DELETE 1회")
  void deletesWhileOff() {
    UUID slot = insertSlot("2026-10-28T21:00:00+09:00", null);
    round();
    String eventId = eventIdOf(slot);
    switchOn(false);
    jdbc.sql("UPDATE schedule_slot SET cancelled_at = now() WHERE id = ?").param(slot).update();

    round();

    assertThat(deletes()).containsExactly("DELETE /guilds/42/scheduled-events/" + eventId);
    assertThat(eventIdOf(slot)).isEmpty();
  }

  @Test
  @DisplayName("FDH-404 케이스 13 — 두 인스턴스가 같은 분에 동시에 돌면 POST는 한쪽에서만")
  void oneInstancePerRound() {
    insertSlot("2026-10-28T21:00:00+09:00", null);
    DiscordEventJob first = job();
    DiscordEventJob second = job();
    CountDownLatch go = new CountDownLatch(1);

    CompletableFuture<Boolean> a = CompletableFuture.supplyAsync(() -> await(go, first));
    CompletableFuture<Boolean> b = CompletableFuture.supplyAsync(() -> await(go, second));
    go.countDown();

    assertThat(List.of(a.join(), b.join())).containsExactlyInAnyOrder(true, false);
    assertThat(posts()).hasSize(1);
  }

  private static boolean await(CountDownLatch go, DiscordEventJob job) {
    try {
      go.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return job.runOnce();
  }

  @Test
  @DisplayName("FDH-404 케이스 16 — 공개 조회는 인증 없이 200, 행 값 그대로이고 NULL이면 null이며 no-store다")
  void publicInvite() {
    jdbc.sql("UPDATE discord_config SET invite_url = 'https://discord.gg/abc' WHERE id = 1")
        .update();

    MvcTestResult present = mvc.get().uri("/v1/discord").exchange();

    assertThat(present).hasStatusOk();
    assertThat(present).bodyText().isEqualTo("{\"inviteUrl\":\"https://discord.gg/abc\"}");
    assertThat(present).headers().hasValue(HttpHeaders.CACHE_CONTROL, "no-store");

    jdbc.sql("UPDATE discord_config SET invite_url = NULL WHERE id = 1").update();

    MvcTestResult empty = mvc.get().uri("/v1/discord").exchange();

    assertThat(empty).hasStatusOk();
    assertThat(empty).bodyText().isEqualTo("{\"inviteUrl\":null}");
  }

  /** 지금 시계로 발급한 회원 토큰. */
  private String token(UUID user) {
    Instant now = clock.instant();
    return TestTokens.sign(
        TestTokens.LOCAL_SECRET,
        new JWTClaimsSet.Builder()
            .subject(user.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(10))))
            .build());
  }
}
