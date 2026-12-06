package com.yris.cowatch.discord.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.discord.repository.DiscordRedisRepository;
import com.yris.cowatch.schedule.dto.interdomain.result.DiscordCancelledSlotResult;
import com.yris.cowatch.schedule.dto.interdomain.result.DiscordSlotResult;
import com.yris.cowatch.schedule.service.ScheduleDiscordEvents;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드 맞추기 한 회차 — 만들기·지우기·스위치·실패 정책. 디스코드는 로컬 HTTP 서버가 받고 편성 표·설정 행·작품 조회·잠금은 흉내 낸다. 실제 표·Redis 위
 * 회차는 통합 테스트가 본다. 표시 이름의 {@code FDH-404 케이스 n}은 {@code
 * yris-docs/story/fdh-404-디스코드-편성-알림/fdh-404-디스코드-편성-알림/spec.md} §4 케이스 표 번호다.
 */
class DiscordEventJobTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String TOKEN = "test-bot-token";
  private static final String GUILD = "123456789012345678";
  private static final Instant NOW = Instant.parse("2026-10-30T03:00:00Z");
  private static final long TITLE_ID = 17;
  private static final SupportedTitle TITLE =
      new SupportedTitle(
          TITLE_ID,
          9L,
          new AnimeTitle("진격의 거인", "Attack on Titan"),
          null,
          null,
          List.of(new Season(1, List.of(episode(103, 3), episode(104, 4)))));

  private final DiscordSettings settings = mock(DiscordSettings.class);
  private final ScheduleDiscordEvents slots = mock(ScheduleDiscordEvents.class);
  private final CatalogClient catalog = mock(CatalogClient.class);
  private final DiscordRedisRepository lock = mock(DiscordRedisRepository.class);

  private HttpServer server;
  private final List<Request> received = new CopyOnWriteArrayList<>();
  private final Queue<Integer> postStatuses = new ArrayDeque<>();
  private final AtomicInteger deleteStatus = new AtomicInteger(204);
  private final AtomicInteger nextEventId = new AtomicInteger(1);
  private DiscordEventClient client;
  private DiscordEventJob job;

  private record Request(
      String method, String path, String authorization, String userAgent, String body) {}

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          received.add(
              new Request(
                  exchange.getRequestMethod(),
                  exchange.getRequestURI().getPath(),
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  exchange.getRequestHeaders().getFirst("User-Agent"),
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
          if ("POST".equals(exchange.getRequestMethod())) {
            Integer status = postStatuses.poll();
            if (status != null && status != 200) {
              exchange.sendResponseHeaders(status, -1);
            } else {
              byte[] body =
                  ("{\"id\":\"e" + nextEventId.getAndIncrement() + "\"}")
                      .getBytes(StandardCharsets.UTF_8);
              exchange.sendResponseHeaders(200, body.length);
              exchange.getResponseBody().write(body);
            }
          } else {
            exchange.sendResponseHeaders(deleteStatus.get(), -1);
          }
          exchange.close();
        });
    server.start();
    DiscordProperties properties = properties(TOKEN, GUILD);
    client = new DiscordEventClient(properties, "https://yris.live/", JSON);
    job = job(properties);

    when(lock.tryLock(anyString(), any())).thenReturn(true);
    when(settings.eventsEnabled()).thenReturn(true);
    when(catalog.findSupportedTitle(TITLE_ID)).thenReturn(Optional.of(TITLE));
    when(slots.cancelledWithEvent()).thenReturn(List.of());
    when(slots.withoutEvent(any())).thenReturn(List.of());
    when(slots.recordEvent(any(), anyString())).thenReturn(true);
  }

  @AfterEach
  void tearDown() {
    job.stop();
    client.shutdown();
    server.stop(0);
  }

  private DiscordProperties properties(String token, String guild) {
    return new DiscordProperties(
        token,
        guild,
        null,
        Duration.ofMillis(10),
        Duration.ofMinutes(1),
        "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v10");
  }

  private DiscordEventJob job(DiscordProperties properties) {
    return new DiscordEventJob(
        settings, slots, catalog, client, lock, properties, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static Episode episode(long id, int number) {
    return new Episode(id, null, number, null, null, null, null);
  }

  private static DiscordSlotResult slot(String id) {
    return new DiscordSlotResult(
        UUID.fromString(id),
        Instant.parse("2026-10-31T11:00:00Z"),
        Instant.parse("2026-10-31T12:30:00Z"),
        TITLE_ID,
        103,
        104,
        OttProvider.NETFLIX);
  }

  private static final String S1 = "00000000-0000-7000-8000-000000000001";
  private static final String S2 = "00000000-0000-7000-8000-000000000002";
  private static final String S3 = "00000000-0000-7000-8000-000000000003";

  private List<Request> posts() {
    return received.stream().filter(r -> r.method().equals("POST")).toList();
  }

  private List<Request> deletes() {
    return received.stream().filter(r -> r.method().equals("DELETE")).toList();
  }

  @Test
  @DisplayName("FDH-404 케이스 1 — 켜짐이면 편성마다 POST 한 번(이름·설명·시작·끝·위치·공개 범위·종류·머리), 응답 id를 행에 적는다")
  void createsEvent() {
    when(slots.withoutEvent(NOW.plus(Duration.ofMinutes(1)))).thenReturn(List.of(slot(S1)));

    assertThat(job.runOnce()).isTrue();

    assertThat(posts()).hasSize(1);
    Request post = posts().getFirst();
    assertThat(post.path()).isEqualTo("/api/v10/guilds/" + GUILD + "/scheduled-events");
    assertThat(post.authorization()).isEqualTo("Bot " + TOKEN);
    assertThat(post.userAgent()).isEqualTo("DiscordBot (https://yris.live, 1)");
    JsonNode body = JSON.readTree(post.body());
    assertThat(body.get("name").asString()).isEqualTo("진격의 거인 1기 3~4화 · 넷플릭스 같이보기");
    assertThat(body.get("description").asString()).isEqualTo(DiscordEventClient.DESCRIPTION);
    assertThat(body.get("privacy_level").asInt()).isEqualTo(2);
    assertThat(body.get("entity_type").asInt()).isEqualTo(3);
    assertThat(body.get("entity_metadata").get("location").asString())
        .isEqualTo("https://yris.live/cowatch");
    assertThat(body.get("scheduled_start_time").asString()).isEqualTo("2026-10-31T11:00:00Z");
    assertThat(body.get("scheduled_end_time").asString()).isEqualTo("2026-10-31T12:30:00Z");
    verify(slots).recordEvent(UUID.fromString(S1), "e1");
  }

  @Test
  @DisplayName("FDH-404 케이스 5 — 꺼짐이면 만들 편성을 고르지도 않고 POST 0회")
  void offCreatesNothing() {
    when(settings.eventsEnabled()).thenReturn(false);
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S1)));

    job.runOnce();

    assertThat(posts()).isEmpty();
    verify(slots, never()).withoutEvent(any());
  }

  @Test
  @DisplayName("FDH-404 케이스 6 — 취소된 편성의 이벤트를 DELETE 하고 행의 이벤트 ID를 비운다")
  void deletesCancelled() {
    when(slots.cancelledWithEvent())
        .thenReturn(List.of(new DiscordCancelledSlotResult(UUID.fromString(S1), "e9")));

    job.runOnce();

    assertThat(deletes())
        .extracting(Request::path)
        .containsExactly("/api/v10/guilds/" + GUILD + "/scheduled-events/e9");
    assertThat(deletes().getFirst().authorization()).isEqualTo("Bot " + TOKEN);
    verify(slots).clearEvent(UUID.fromString(S1), "e9");
  }

  @Test
  @DisplayName("FDH-404 케이스 7 — 스위치가 꺼져 있어도 취소된 편성의 이벤트는 지운다")
  void deletesWhileOff() {
    when(settings.eventsEnabled()).thenReturn(false);
    when(slots.cancelledWithEvent())
        .thenReturn(List.of(new DiscordCancelledSlotResult(UUID.fromString(S1), "e9")));

    job.runOnce();

    assertThat(deletes()).hasSize(1);
    verify(slots).clearEvent(UUID.fromString(S1), "e9");
  }

  @Test
  @DisplayName("FDH-404 케이스 8 — DELETE가 404면 지운 것으로 보고 ID를 비우며 WARN을 남기지 않는다")
  void alreadyDeleted() {
    deleteStatus.set(404);
    when(slots.cancelledWithEvent())
        .thenReturn(List.of(new DiscordCancelledSlotResult(UUID.fromString(S1), "e9")));

    try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
      job.runOnce();

      assertThat(logs.warnings()).isEmpty();
    }
    verify(slots).clearEvent(UUID.fromString(S1), "e9");
  }

  @Test
  @DisplayName("지우기가 500이면 ID를 비우지 않고 WARN, 다음 편성으로 간다")
  void deleteFailureKeepsId() {
    deleteStatus.set(500);
    when(slots.cancelledWithEvent())
        .thenReturn(
            List.of(
                new DiscordCancelledSlotResult(UUID.fromString(S1), "e8"),
                new DiscordCancelledSlotResult(UUID.fromString(S2), "e9")));

    try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
      job.runOnce();

      assertThat(logs.events())
          .filteredOn(e -> e.level().equals("WARN"))
          .extracting(e -> e.keyValues().get("event"))
          .containsExactly("cowatch.discord.event.failed", "cowatch.discord.event.failed");
    }
    assertThat(deletes()).hasSize(2);
    verify(slots, never()).clearEvent(any(), anyString());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {429, 401, 403})
  @DisplayName("FDH-404 케이스 9 — POST가 429·401·403이면 첫 편성에서 회차를 멈추고(POST 1회) WARN, 다음 회차에 이어 간다")
  void stopsRound(int status) {
    postStatuses.add(status);
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S1), slot(S2), slot(S3)));

    try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
      job.runOnce();

      CapturedLogs.Event warn = logs.events().getFirst();
      assertThat(warn.level()).isEqualTo("WARN");
      assertThat(warn.keyValues())
          .containsEntry("event", "cowatch.discord.event.failed")
          .containsEntry("status", status)
          .containsEntry("slotId", UUID.fromString(S1));
      assertThat(logs.fullTexts()).noneMatch(text -> text.contains(TOKEN));
    }
    assertThat(posts()).hasSize(1);
    verify(slots, never()).recordEvent(any(), anyString());

    job.runOnce();

    assertThat(posts()).hasSize(4);
    verify(slots).recordEvent(UUID.fromString(S1), "e1");
  }

  @Test
  @DisplayName("FDH-404 케이스 9 — 지우기 중 429면 만들기 단계까지 멈춘다")
  void deleteRateLimitStopsCreates() {
    deleteStatus.set(429);
    when(slots.cancelledWithEvent())
        .thenReturn(List.of(new DiscordCancelledSlotResult(UUID.fromString(S1), "e9")));
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S2)));

    job.runOnce();

    assertThat(deletes()).hasSize(1);
    assertThat(posts()).isEmpty();
  }

  @Test
  @DisplayName("FDH-404 케이스 10 — 첫 POST가 500이면 그 편성만 건너뛰고 두 번째는 만든다")
  void skipsOneFailure() {
    postStatuses.add(500);
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S1), slot(S2)));

    job.runOnce();

    assertThat(posts()).hasSize(2);
    verify(slots, never()).recordEvent(UUID.fromString(S1), "e1");
    verify(slots).recordEvent(UUID.fromString(S2), "e1");
  }

  @Test
  @DisplayName("FDH-404 케이스 11 — 작품을 찾지 못한 편성은 POST 하지 않고 행을 그대로 둔다")
  void skipsHiddenTitle() {
    when(catalog.findSupportedTitle(TITLE_ID)).thenReturn(Optional.empty());
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S1)));

    job.runOnce();

    assertThat(posts()).isEmpty();
    verify(slots, never()).recordEvent(any(), anyString());
  }

  @Test
  @DisplayName("이벤트를 만들었는데 ID를 적지 못하면 ERROR에 편성·이벤트 ID를 남기고 회차를 멈춘다")
  void recordFailure() {
    when(slots.withoutEvent(any())).thenReturn(List.of(slot(S1), slot(S2)));
    when(slots.recordEvent(any(), anyString()))
        .thenThrow(new DataAccessResourceFailureException("db down"));

    try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
      job.runOnce();

      assertThat(logs.errors()).singleElement().asString().contains(S1).contains("e1");
    }
    assertThat(posts()).hasSize(1);
    verify(lock).releaseLock(anyString());
  }

  @Test
  @DisplayName("FDH-404 케이스 14 — 토큰이나 서버 ID가 비면 작업을 띄우지 않고 INFO 한 줄, 잠금·디스코드 호출 0회")
  void notConfigured() {
    for (DiscordProperties blank : List.of(properties("", GUILD), properties(TOKEN, " "))) {
      DiscordEventJob off = job(blank);
      try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
        off.start();

        assertThat(off.isRunning()).isTrue();
        assertThat(logs.infos())
            .containsExactly("discord events off — bot token or guild id is empty");
      } finally {
        off.stop();
      }
    }
    verify(lock, after(200).never()).tryLock(anyString(), any());
    assertThat(received).isEmpty();
  }

  @Test
  @DisplayName("주입값이 있으면 주기마다 회차를 돈다")
  void scheduledWhenConfigured() {
    job.start();

    verify(lock, timeout(2_000).atLeast(2)).tryLock(anyString(), any());
  }

  @Test
  @DisplayName("FDH-404 케이스 15 — 설정 행을 읽지 못하면 그 회차의 디스코드 호출 0회, WARN, 잠금을 푼다")
  void settingsReadFailure() {
    when(settings.eventsEnabled()).thenThrow(new DataAccessResourceFailureException("db down"));
    when(slots.cancelledWithEvent())
        .thenReturn(List.of(new DiscordCancelledSlotResult(UUID.fromString(S1), "e9")));

    try (CapturedLogs logs = CapturedLogs.of(DiscordEventJob.class)) {
      job.runOnce();

      assertThat(logs.warnings()).singleElement().asString().contains("settings read failed");
    }
    assertThat(received).isEmpty();
    verify(slots, never()).cancelledWithEvent();
    verify(lock).releaseLock(anyString());
  }

  @Test
  @DisplayName("FDH-404 케이스 13 — 잠금을 잡지 못하면 아무것도 하지 않는다")
  void lockHeld() {
    when(lock.tryLock(anyString(), any())).thenReturn(false);

    assertThat(job.runOnce()).isFalse();

    verify(settings, never()).eventsEnabled();
    assertThat(received).isEmpty();
  }
}
