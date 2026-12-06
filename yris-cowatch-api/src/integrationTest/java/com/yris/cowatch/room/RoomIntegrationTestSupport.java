package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.room.service.StubRoomFixtures;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 통합 테스트 공통 — {@code stub} 프로파일(고정 방 R1·R2·R3, 고정 닉네임) + Testcontainers PostgreSQL·Redis.
 *
 * <p>테스트마다 DB·Redis를 비우고 고정 방을 다시 넣는다. Redis는 첫 조회의 복구가 채운다. 서버 안 사건은 스레드와 무관하게 모으는 수집기로 센다.
 */
@PostgresSpringBootTest
@ActiveProfiles("stub")
@AutoConfigureMockMvc
@Import(RoomIntegrationTestSupport.EventRecorder.class)
public abstract class RoomIntegrationTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();

  /** 고정 데이터 밖 사용자 — 어느 방에도 참여하지 않았다. */
  static final UUID U5 = UUID.fromString("00000000-0000-7000-8000-000000000005");

  @Autowired MockMvcTester mvc;
  @Autowired StringRedisTemplate redis;
  @Autowired JdbcClient jdbc;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StubRoomFixtures fixtures;
  @Autowired EventRecorder events;
  @Autowired MeterRegistry meters;

  @BeforeEach
  void resetRooms() {
    databaseCleaner.clear();
    flushRedis();
    fixtures.reset();
    events.clear();
  }

  /**
   * 고정 방을 RDS에서 끝난 방으로 둔다(사건·Redis 쓰기 없음) — 그 방의 방장(R1은 U1, R2는 U2)이 어느 방의 방장도 아닌 상태에서 시작하게. 열린 방의
   * 방장은 방을 더 만들지 못하고(방장 방 수 상한), 위임에서는 다른 후보 뒤로 밀린다.
   */
  void endFixtureRooms(UUID... roomUids) {
    jdbc.sql(
            """
            UPDATE room SET status = 'ENDED', end_reason = 'RESET', ended_at = now(), updated_at = now()
             WHERE room_uid IN (:uids) AND status = 'LIVE'
            """)
        .param("uids", java.util.List.of(roomUids))
        .update();
  }

  void flushRedis() {
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  MvcTestResult create(UUID user, String body) {
    return mvc.post()
        .uri("/v1/rooms")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** 공개방 생성 본문. */
  static String roomBody(String title, long titleId, long start, long end) {
    return """
        {"title": %s, "visibility": "PUBLIC", "cowatchTitleId": %d,
         "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d}}
        """
        .formatted(JSON.writeValueAsString(title), titleId, start, end);
  }

  /** A1 2기 1~12화 공개방을 만들고 방 ID를 돌려준다. */
  String createA1Room(UUID user) {
    MvcTestResult result = create(user, roomBody("3기 정주행", 17, 4127, 4138));
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  /** 요청 헤더(방문자 번호·기록 거부·Origin 등)를 더 실은 생성. */
  MvcTestResult create(UUID user, String body, Map<String, String> headers) {
    return createWithToken(TestTokens.access(user), body, headers);
  }

  /** 주어진 액세스 토큰(시스템 계정 토큰 등)으로, 요청 헤더를 더 실은 생성. */
  MvcTestResult createWithToken(String accessToken, String body, Map<String, String> headers) {
    var request =
        mvc.post()
            .uri("/v1/rooms")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);
    for (Map.Entry<String, String> header : headers.entrySet()) {
      request = request.header(header.getKey(), header.getValue());
    }
    return request.exchange();
  }

  /** 시스템 계정(봇) 토큰으로 A1 2기 1~12화 공개방을 만들고 방 ID를 돌려준다 — 봇이 연 방. */
  String createA1BotRoom(UUID user) {
    MvcTestResult result =
        createWithToken(
            TestTokens.systemAccess(user), roomBody("시계 봇 방", 17, 4127, 4138), Map.of());
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  /** 주어진 액세스 토큰으로 본문 없이 입장한다. */
  MvcTestResult joinWithToken(String accessToken, String roomId) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/join", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
        .exchange();
  }

  /** RDS 방 행의 봇이 연 방 칸. */
  boolean createdBySystemRow(String roomId) {
    return jdbc.sql("SELECT created_by_system FROM room WHERE room_uid = :uid")
        .param("uid", uidOf(roomId))
        .query(Boolean.class)
        .single();
  }

  /** 로비 요약 JSON — 없으면 null. */
  JsonNode summaryJson(String roomId) {
    String value = redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId);
    return value == null ? null : JSON.readTree(value);
  }

  /** 요청 헤더를 더 실은 본문 없는 입장. */
  MvcTestResult join(UUID user, String roomId, Map<String, String> headers) {
    var request =
        mvc.post()
            .uri("/v1/rooms/{roomId}/join", roomId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user));
    for (Map.Entry<String, String> header : headers.entrySet()) {
      request = request.header(header.getKey(), header.getValue());
    }
    return request.exchange();
  }

  /** 이용 사건 줄을 모은다 — try-with-resources로 쓴다. */
  static CapturedLogs usageLogs() {
    return CapturedLogs.named("yris.event");
  }

  /** 모은 이용 사건 줄 중 그 사건의 키-값 — 발생 순서대로. */
  static List<Map<String, Object>> usage(CapturedLogs logs, String category) {
    return logs.events().stream()
        .filter(e -> e.message().equals("cowatch." + category))
        .map(CapturedLogs.Event::keyValues)
        .toList();
  }

  MvcTestResult join(UUID user, String roomId) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/join", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .exchange();
  }

  MvcTestResult get(UUID user, String roomId) {
    return mvc.get()
        .uri("/v1/rooms/{roomId}", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .exchange();
  }

  MvcTestResult participations(UUID user) {
    return mvc.get()
        .uri("/v1/participations")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .exchange();
  }

  static JsonNode json(MvcTestResult result) {
    return JSON.readTree(result.getResponse().getContentAsByteArray());
  }

  static String problemType(MvcTestResult result) {
    return json(result).get("type").asString();
  }

  /** 태그가 맞는 카운터 전부의 합 — 적지 않은 태그(방 지표의 {@code bot_room} 등)로 나뉜 계열도 함께 센다. */
  double counter(String name, String... tags) {
    return meters.find(name).tags(tags).counters().stream().mapToDouble(Counter::count).sum();
  }

  String info(String roomId) {
    return "cowatch:room:room:" + roomId + ":info";
  }

  String members(String roomId) {
    return "cowatch:room:room:" + roomId + ":members";
  }

  String kicked(String roomId) {
    return "cowatch:room:room:" + roomId + ":kicked";
  }

  String joinOrder(String roomId) {
    return "cowatch:room:room:" + roomId + ":join-order";
  }

  /** 끝난 방의 종료 시각을 지금부터 {@code hoursAgo}시간 전으로 옮긴다. */
  void endedHoursAgo(String roomId, int hoursAgo) {
    jdbc.sql("UPDATE room SET ended_at = now() - make_interval(hours => :h) WHERE room_uid = :uid")
        .param("h", hoursAgo)
        .param("uid", uidOf(roomId))
        .update();
  }

  static UUID uidOf(String roomId) {
    String hex = roomId.substring(2);
    return UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
  }

  /** 서버 안 사건을 발행 스레드와 무관하게 모은다. */
  @TestConfiguration
  public static class EventRecorder {

    final List<Object> recorded = new CopyOnWriteArrayList<>();

    @EventListener
    void onCreated(RoomCreated event) {
      recorded.add(event);
    }

    @EventListener
    void onJoined(RoomJoined event) {
      recorded.add(event);
    }

    @EventListener
    void onHostChanged(HostChanged event) {
      recorded.add(event);
    }

    @EventListener
    void onEnded(RoomEnded event) {
      recorded.add(event);
    }

    @EventListener
    void onKicked(MemberKicked event) {
      recorded.add(event);
    }

    <T> List<T> of(Class<T> type) {
      return recorded.stream().filter(type::isInstance).map(type::cast).toList();
    }

    void clear() {
      recorded.clear();
    }
  }
}
