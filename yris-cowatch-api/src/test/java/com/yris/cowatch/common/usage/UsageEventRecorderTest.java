package com.yris.cowatch.common.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.read.ListAppender;
import com.yris.cowatch.common.room.RoomVisibility;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이용 사건 기록기 — 사건별 칸 집합, 실제 구조화 로그 형식의 JSON 모양, 꺼짐, 예외 삼킴.
 *
 * <p>로그 형식은 {@code application.yaml}의 {@code logging.structured} 설정을 그대로 읽은 스프링 부트 인코더로 낸다.
 */
class UsageEventRecorderTest {

  private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

  private static final Set<String> COMMON =
      Set.of(
          "event_id", "action", "category", "visitor_id", "visitor_source", "logged_in", "client");

  /** 사건별 칸(FDH-336) — 공통 칸 상수에는 넣지 않는다. */
  private static final String SYSTEM_ACCOUNT = "system_account";

  private static final Set<String> FORBIDDEN =
      Set.of(
          "userId",
          "roomId",
          "clientIp",
          "userAgent",
          "xClient",
          "text",
          "joinCode",
          "requestId",
          "messageId",
          "event",
          "result",
          "timestamp",
          "service",
          "logger");

  private final LoggerContext context = new LoggerContext();
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private UsageEventRecorder recorder;

  @BeforeEach
  void attach() {
    context.setMDCAdapter(new LogbackMDCAdapter());
    ch.qos.logback.classic.Logger logger = context.getLogger(UsageEventRecorder.LOGGER_NAME);
    appender.setContext(context);
    appender.start();
    logger.addAppender(appender);
    recorder = new UsageEventRecorder(logger, true);
  }

  @AfterEach
  void detach() {
    appender.stop();
    context.stop();
  }

  private void recordAll(UsageContext usage) {
    recorder.roomCreated(usage, 17, 9L, RoomVisibility.PUBLIC);
    recorder.roomJoined(usage, JoinEventOutcome.NEW);
    recorder.connected(usage);
    recorder.chatSent(usage);
  }

  /** 사건 줄에 실린 키를 실린 순서대로 — 같은 키가 두 번 실려도 그대로 두 번 나온다({@link #pairs}는 맵이라 하나로 덮는다). */
  private static List<String> keys(ILoggingEvent event) {
    return event.getKeyValuePairs().stream().map(pair -> pair.key).toList();
  }

  private static Map<String, Object> pairs(ILoggingEvent event) {
    Map<String, Object> pairs = new java.util.LinkedHashMap<>();
    for (KeyValuePair pair : event.getKeyValuePairs()) {
      pairs.put(pair.key, pair.value);
    }
    return pairs;
  }

  @Nested
  @DisplayName("칸 집합")
  class Fields {

    @Test
    @DisplayName(
        "사건마다 공통 칸과 그 사건의 칸만 싣고 금지 키는 없다 — FDH-336 케이스 42: 네 사건 모두 사건별 칸 system_account를 싣고"
            + " 공통 칸에는 없다")
    void exactKeySets() {
      recordAll(new UsageContext(VISITOR, false, "web", false));

      List<ILoggingEvent> events = appender.list;
      assertThat(events).hasSize(4);
      assertThat(events)
          .extracting(ILoggingEvent::getFormattedMessage)
          .containsExactly(
              "cowatch.room_create", "cowatch.room_join", "cowatch.connect", "cowatch.chat_send");
      assertThat(pairs(events.get(0)).keySet())
          .containsExactlyInAnyOrderElementsOf(
              union(COMMON, Set.of("cowatch_title_id", "anime_id", "visibility", SYSTEM_ACCOUNT)));
      assertThat(pairs(events.get(1)).keySet())
          .containsExactlyInAnyOrderElementsOf(union(COMMON, Set.of("outcome", SYSTEM_ACCOUNT)));
      assertThat(pairs(events.get(2)).keySet())
          .containsExactlyInAnyOrderElementsOf(union(COMMON, Set.of(SYSTEM_ACCOUNT)));
      assertThat(pairs(events.get(3)).keySet())
          .containsExactlyInAnyOrderElementsOf(union(COMMON, Set.of(SYSTEM_ACCOUNT)));
      assertThat(COMMON).doesNotContain(SYSTEM_ACCOUNT);
      for (ILoggingEvent event : events) {
        assertThat(pairs(event)).containsEntry(SYSTEM_ACCOUNT, false);
        // 공통 칸 빌더가 system_account를 같이 실으면 사건별 칸과 겹쳐 두 번 실린다 — 맵으로 접기 전 목록에서 본다.
        assertThat(keys(event)).as(event.getFormattedMessage()).doesNotHaveDuplicates();
        assertThat(keys(event)).filteredOn(SYSTEM_ACCOUNT::equals).hasSize(1);
      }
      for (ILoggingEvent event : events) {
        assertThat(pairs(event).keySet()).doesNotContainAnyElementsOf(FORBIDDEN);
        assertThat(event.getLevel().toString()).isEqualTo("INFO");
        assertThat(event.getLoggerName()).isEqualTo("yris.event");
      }
    }

    @Test
    @DisplayName("공통 칸 값 — action·category·번호·출처·logged_in, event_id는 호출마다 새 UUID")
    void commonValues() {
      recordAll(new UsageContext(VISITOR, false, "extension", false));

      Set<Object> eventIds = new HashSet<>();
      for (ILoggingEvent event : appender.list) {
        Map<String, Object> pairs = pairs(event);
        assertThat(pairs)
            .containsEntry("action", "cowatch")
            .containsEntry("visitor_id", VISITOR.toString())
            .containsEntry("visitor_source", "header")
            .containsEntry("logged_in", true)
            .containsEntry("client", "extension");
        assertThat(event.getFormattedMessage()).isEqualTo("cowatch." + pairs.get("category"));
        UUID.fromString((String) pairs.get("event_id"));
        eventIds.add(pairs.get("event_id"));
      }
      assertThat(eventIds).hasSize(4);
      assertThat(pairs(appender.list.get(0)))
          .containsEntry("cowatch_title_id", 17L)
          .containsEntry("anime_id", 9L)
          .containsEntry("visibility", "public");
      assertThat(pairs(appender.list.get(1))).containsEntry("outcome", "new");
    }

    @Test
    @DisplayName("비회원 토큰의 사건은 logged_in이 false다 — 같이보기 네 사건과 방 나감 모두")
    void guestIsNotLoggedIn() {
      UsageContext guest = new UsageContext(VISITOR, false, "web", false, true);
      recordAll(guest);
      recorder.roomLeft(guest, 30);

      assertThat(appender.list).hasSize(5);
      for (ILoggingEvent event : appender.list) {
        assertThat(pairs(event)).as(event.getFormattedMessage()).containsEntry("logged_in", false);
      }
    }

    @Test
    @DisplayName("거부면 번호 없이 opted_out, 받은 값이 없으면 번호·출처 null — 키는 남는다")
    void optOutAndMissing() {
      recorder.connected(new UsageContext(VISITOR, true, "web", false));
      recorder.connected(UsageContext.NONE);
      recorder.connected(null);

      assertThat(pairs(appender.list.get(0)))
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", "opted_out");
      for (ILoggingEvent event : appender.list.subList(1, 3)) {
        assertThat(pairs(event))
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", null)
            .containsEntry("client", null);
      }
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 43 — 시스템 표시가 있는 기록 거부 문맥이면 네 사건 모두 번호 없이 opted_out이고 system_account는 참이다")
    void systemAccountSurvivesOptOut() {
      recordAll(new UsageContext(VISITOR, true, "extension", true));

      assertThat(appender.list).hasSize(4);
      for (ILoggingEvent event : appender.list) {
        assertThat(pairs(event))
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", "opted_out")
            .containsEntry(SYSTEM_ACCOUNT, true);
      }
    }

    @Test
    @DisplayName("문맥이 null이면 system_account는 거짓이다 — 키는 남는다")
    void systemAccountFalseWithoutContext() {
      recorder.connected(null);

      assertThat(pairs(appender.list.getFirst())).containsEntry(SYSTEM_ACCOUNT, false);
    }

    @Test
    @DisplayName("비번방은 visibility=private, 미연결 작품은 anime_id null")
    void privateRoomWithoutGuide() {
      recorder.roomCreated(UsageContext.NONE, 42, null, RoomVisibility.PRIVATE);

      assertThat(pairs(appender.list.getFirst()))
          .containsEntry("visibility", "private")
          .containsEntry("anime_id", null)
          .containsEntry("cowatch_title_id", 42L);
    }
  }

  @Nested
  @DisplayName("실제 구조화 로그 형식")
  class Json {

    private StructuredLogEncoder encoder;

    @BeforeEach
    void startEncoder() throws IOException {
      StandardEnvironment environment = new StandardEnvironment();
      new YamlPropertySourceLoader()
          .load("application", new ClassPathResource("application.yaml"))
          .forEach(environment.getPropertySources()::addLast);
      context.putObject(Environment.class.getName(), environment);
      encoder = new StructuredLogEncoder();
      encoder.setContext(context);
      encoder.setFormat(environment.getProperty("logging.structured.format.console"));
      encoder.start();
    }

    @AfterEach
    void stopEncoder() {
      encoder.stop();
    }

    private JsonNode line(ILoggingEvent event) {
      String text = new String(encoder.encode(event), StandardCharsets.UTF_8);
      assertThat(text.strip()).doesNotContain("\n");
      return JsonMapper.builder().build().readTree(text);
    }

    @Test
    @DisplayName("4종 모두 칸이 맨 위에 오고 null 칸을 유지하며 숫자·불리언은 JSON 타입 그대로다")
    void shapeAndTypes() {
      recorder.roomCreated(UsageContext.NONE, 17, 9L, RoomVisibility.PUBLIC);
      recorder.roomJoined(
          new UsageContext(VISITOR, false, "web", false), JoinEventOutcome.ROOM_ENDED);
      recorder.connected(new UsageContext(VISITOR, true, "extension", false));
      recorder.chatSent(new UsageContext(VISITOR, false, "extension", false));

      List<JsonNode> lines = appender.list.stream().map(this::line).toList();
      for (JsonNode json : lines) {
        assertThat(json.get("logger").asString()).isEqualTo("yris.event");
        assertThat(json.get("service").asString()).isEqualTo("yris-cowatch-api");
        assertThat(json.has("timestamp")).isTrue();
        assertThat(json.get("message").asString())
            .isEqualTo("cowatch." + json.get("category").asString());
        assertThat(json.get("action").asString()).isEqualTo("cowatch");
        assertThat(json.get("logged_in").isBoolean()).isTrue();
        assertThat(json.get("logged_in").asBoolean()).isTrue();
        assertThat(json.has("visitor_id")).isTrue();
        assertThat(json.has("visitor_source")).isTrue();
        assertThat(json.has("client")).isTrue();
      }
      JsonNode created = lines.get(0);
      assertThat(created.get("visitor_id").isNull()).isTrue();
      assertThat(created.get("visitor_source").isNull()).isTrue();
      assertThat(created.get("client").isNull()).isTrue();
      assertThat(created.get("cowatch_title_id").isIntegralNumber()).isTrue();
      assertThat(created.get("cowatch_title_id").asLong()).isEqualTo(17);
      assertThat(created.get("anime_id").isIntegralNumber()).isTrue();
      assertThat(created.get("anime_id").asLong()).isEqualTo(9);
      assertThat(created.get("visibility").asString()).isEqualTo("public");
      assertThat(lines.get(1).get("outcome").asString()).isEqualTo("room_ended");
      assertThat(lines.get(1).get("visitor_id").asString()).isEqualTo(VISITOR.toString());
      assertThat(lines.get(2).get("visitor_id").isNull()).isTrue();
      assertThat(lines.get(2).get("visitor_source").asString()).isEqualTo("opted_out");
      assertThat(lines.get(3).get("client").asString()).isEqualTo("extension");
    }

    @Test
    @DisplayName("FDH-336 케이스 42·43 — system_account는 네 사건 모두 JSON 불리언이다(기록 거부 문맥 포함)")
    void systemAccountIsJsonBoolean() {
      recordAll(new UsageContext(VISITOR, true, "web", true));
      recordAll(UsageContext.NONE);

      List<JsonNode> lines = appender.list.stream().map(this::line).toList();
      assertThat(lines).hasSize(8);
      for (int i = 0; i < lines.size(); i++) {
        JsonNode value = lines.get(i).get(SYSTEM_ACCOUNT);
        assertThat(value.isBoolean()).as("줄 %d", i).isTrue();
        assertThat(value.asBoolean()).as("줄 %d", i).isEqualTo(i < 4);
      }
    }

    @Test
    @DisplayName("미연결 작품의 anime_id는 JSON null이다")
    void nullAnimeId() {
      recorder.roomCreated(UsageContext.NONE, 17, null, RoomVisibility.PRIVATE);

      JsonNode json = line(appender.list.getFirst());
      assertThat(json.has("anime_id")).isTrue();
      assertThat(json.get("anime_id").isNull()).isTrue();
      assertThat(json.get("visibility").asString()).isEqualTo("private");
    }
  }

  @Nested
  @DisplayName("방에서 나감(FDH-352)")
  class RoomLeave {

    @Test
    @DisplayName("케이스 21 — room_leave는 공통 칸과 정수 dwell_sec만 싣는다")
    void carriesDwell() {
      recorder.roomLeft(new UsageContext(VISITOR, false, "extension", false), 60);

      assertThat(appender.list).hasSize(1);
      ILoggingEvent event = appender.list.getFirst();
      assertThat(event.getFormattedMessage()).isEqualTo("cowatch.room_leave");
      assertThat(pairs(event).keySet())
          .containsExactlyInAnyOrderElementsOf(union(COMMON, Set.of("dwell_sec")));
      assertThat(pairs(event))
          .containsEntry("category", "room_leave")
          .containsEntry("dwell_sec", 60L)
          .containsEntry("visitor_id", VISITOR.toString())
          .containsEntry("client", "extension");
      assertThat(pairs(event).keySet()).doesNotContainAnyElementsOf(FORBIDDEN);
    }
  }

  @Nested
  @DisplayName("꺼짐·실패 격리")
  class Guards {

    @Test
    @DisplayName("꺼진 기록기는 로거를 한 번도 부르지 않는다")
    void disabledDoesNothing() {
      Logger logger = mock(Logger.class);
      UsageEventRecorder disabled = new UsageEventRecorder(logger, false);

      disabled.roomCreated(UsageContext.NONE, 17, 9L, RoomVisibility.PUBLIC);
      disabled.roomJoined(UsageContext.NONE, JoinEventOutcome.NEW);
      disabled.connected(UsageContext.NONE);
      disabled.chatSent(UsageContext.NONE);
      disabled.roomLeft(UsageContext.NONE, 60);

      verifyNoInteractions(logger);
    }

    @Test
    @DisplayName("로거가 던져도 4종 모두 예외를 삼킨다")
    void swallowsLoggerFailure() {
      Logger logger = mock(Logger.class);
      when(logger.atInfo()).thenThrow(new IllegalStateException("broken appender"));
      UsageEventRecorder broken = new UsageEventRecorder(logger, true);

      assertThatCode(
              () -> {
                broken.roomCreated(UsageContext.NONE, 17, 9L, RoomVisibility.PUBLIC);
                broken.roomJoined(UsageContext.NONE, JoinEventOutcome.NEW);
                broken.connected(UsageContext.NONE);
                broken.chatSent(UsageContext.NONE);
                broken.roomLeft(UsageContext.NONE, 60);
              })
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("YRIS_USAGE_EVENTS_ENABLED 없이 읽은 application.yaml의 켜기 값은 false다")
    void disabledByDefault() throws IOException {
      MutablePropertySources sources = new MutablePropertySources();
      new YamlPropertySourceLoader()
          .load("application", new ClassPathResource("application.yaml"))
          .forEach(sources::addLast);

      assertThat(
              new PropertySourcesPropertyResolver(sources)
                  .getProperty("yris.usage-events.enabled", Boolean.class))
          .isFalse();
    }
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    Set<String> all = new HashSet<>(a);
    all.addAll(b);
    return all;
  }
}
