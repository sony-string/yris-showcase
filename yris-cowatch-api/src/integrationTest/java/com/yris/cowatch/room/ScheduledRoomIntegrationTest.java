package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 편성 방 — 시스템 계정이 방 만들기 몸통에 편성 ID를 실어 편성과 방을 잇는다(편성표 계약 「봇 방과 잇기」).
 *
 * <p>편성 행은 앱 시계 기준으로 표에 직접 넣는다(편성 넣기 API는 회원 전용이고 시작이 앞으로 5분 넘게 남아야 해 지금 진행 중인 편성을 만들 수 없다). 시작은 표
 * 제약대로 30분 단위로 맞춘다. 편성표가 작품·회차를 외래키로 가리켜 테스트마다 A1·A2 작품 행을 다시 넣는다. A1은 작품 17, 회차 4127~4138이다.
 */
class ScheduledRoomIntegrationTest extends LobbyIntegrationTestSupport {

  private static final ZoneId KST = ZoneId.of("Asia/Seoul");
  private static final String SUMMARY = "cowatch:room:lobby:summary";
  private static final String RECONCILE_LOCK = "cowatch:room:lobby:reconcile-lock";
  private static final long A1 = 17;
  private static final long EP1 = 4127;
  private static final long EP2 = 4128;
  private static final long HALF_HOUR_SEC = 1800;

  @Autowired CatalogStubSeeder catalogSeeder;
  @Autowired LobbyReconciler reconciler;
  @Autowired RoomLifecycle lifecycle;
  @Autowired ScheduleRoomLinker linker;
  @Autowired Clock clock;

  private UUID bot;

  @BeforeEach
  void seedCatalog() {
    catalogSeeder.seed();
    bot = UUID.randomUUID();
  }

  /** 운영 편성 한 행(A1)을 넣고 편성 ID를 돌려준다. */
  private String insertSlot(Instant startsAt, Duration length, long start, long end) {
    UUID id = UUID.randomUUID();
    Instant weekStart =
        startsAt
            .atZone(KST)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .truncatedTo(ChronoUnit.DAYS)
            .toInstant();
    jdbc.sql(
            """
            INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                       start_cowatch_episode_id, end_cowatch_episode_id,
                                       scheduled_by, room_uid, created_at, updated_at)
            VALUES (:id, :weekStart, :startsAt, :endsAt, :title, :start, :end, NULL, NULL,
                    now(), now())
            """)
        .param("id", id)
        .param("weekStart", utc(weekStart))
        .param("startsAt", utc(startsAt))
        .param("endsAt", utc(startsAt.plus(length)))
        .param("title", A1)
        .param("start", start)
        .param("end", end)
        .update();
    return id.toString();
  }

  /** 지금이 든 30분 칸의 시작 — 편성 시작은 30분 단위여야 한다(V21 제약). */
  private Instant halfHourFloor() {
    long epochSecond = clock.instant().getEpochSecond();
    return Instant.ofEpochSecond(epochSecond - Math.floorMod(epochSecond, HALF_HOUR_SEC));
  }

  /** 지금 진행 중인 편성(지금이 든 30분 칸에 시작, 1시간) — 주 경계와 무관하게 이번 주 조회에 나온다. */
  private Instant runningStartsAt() {
    return halfHourFloor();
  }

  private String runningSlot() {
    return insertSlot(runningStartsAt(), Duration.ofHours(1), EP1, EP2);
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static String scheduledBody(long start, long end, String slotId) {
    return """
        {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": %d,
         "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d},
         "scheduleSlotId": %s}
        """
        .formatted(A1, start, end, JSON.writeValueAsString(slotId));
  }

  private MvcTestResult createScheduled(UUID user, String slotId) {
    return createWithToken(
        TestTokens.systemAccess(user), scheduledBody(EP1, EP2, slotId), Map.of());
  }

  private String createScheduledRoom(String slotId) {
    MvcTestResult result = createScheduled(bot, slotId);
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  private JsonNode scheduleSlot(String slotId) {
    MvcTestResult week = mvc.get().uri("/v1/schedule").exchange();
    assertThat(week).hasStatusOk();
    for (JsonNode slot : json(week).get("slots")) {
      if (slot.get("slotId").asString().equals(slotId)) {
        return slot;
      }
    }
    throw new AssertionError("no slot " + slotId);
  }

  private JsonNode lobbyItem(String roomId) {
    for (JsonNode item : json(lobby()).get("items")) {
      if (item.get("roomId").asString().equals(roomId)) {
        return item;
      }
    }
    throw new AssertionError("no lobby item " + roomId);
  }

  private static Instant instantOf(JsonNode node) {
    return node == null || node.isNull() ? null : Instant.parse(node.asString());
  }

  private UUID slotRoomUid(String slotId) {
    return jdbc.sql("SELECT room_uid FROM schedule_slot WHERE id = :id")
        .param("id", UUID.fromString(slotId))
        .query(UUID.class)
        .optional()
        .orElse(null);
  }

  private long roomsCreatedBy(UUID user) {
    return jdbc.sql("SELECT count(*) FROM room WHERE created_by = :u")
        .param("u", user)
        .query(Long.class)
        .single();
  }

  private long liveRoomsHostedBy(UUID user) {
    return jdbc.sql("SELECT count(*) FROM room WHERE host_uid = :u AND status = 'LIVE'")
        .param("u", user)
        .query(Long.class)
        .single();
  }

  /** 로비에서 편성 시작 시각을 실은 항목 수. */
  private long scheduledLobbyCards() {
    long cards = 0;
    for (JsonNode item : json(lobby()).get("items")) {
      if (!item.get("scheduledStartsAt").isNull()) {
        cards++;
      }
    }
    return cards;
  }

  /** REST로 만든 방을 생성 유예(10초) 밖으로 옮긴다 — 대조는 갓 생긴 방을 되살리지 않는다. */
  private void createdLongAgo(String roomId) {
    jdbc.sql("UPDATE room SET created_at = now() - interval '20 seconds' WHERE room_uid = :uid")
        .param("uid", uidOf(roomId))
        .update();
  }

  /** 거절된 생성이 RDS·Redis에 아무것도 남기지 않았다. */
  private void assertNothingLeft(UUID user, String slotId) {
    assertThat(roomsCreatedBy(user)).as("방 행 없음").isZero();
    assertThat(redis.keys("cowatch:room:room:*")).as("Redis 방 키 없음").isEmpty();
    assertThat(redis.opsForHash().size(SUMMARY)).as("로비 요약 없음").isZero();
    assertThat(redis.hasKey("cowatch:room:create-lock:" + user)).as("생성 잠금 풂").isFalse();
    if (slotId != null) {
      assertThat(slotRoomUid(slotId)).as("편성에 이어진 방 없음").isNull();
    }
  }

  @Nested
  @DisplayName("편성 방 만들기")
  class Create {

    @Test
    @DisplayName("시스템 계정이 맞는 편성 ID로 만들면 200이고 응답·로비·단건·편성표가 모두 이 방과 편성 시작 시각을 가리킨다")
    void linksScheduledRoom() {
      String slotId = runningSlot();
      Instant startsAt = runningStartsAt();

      MvcTestResult created = createScheduled(bot, slotId);

      assertThat(created).hasStatusOk();
      String roomId = json(created).get("roomId").asString();
      assertThat(instantOf(json(created).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(slotRoomUid(slotId)).isEqualTo(uidOf(roomId));
      assertThat(instantOf(summaryJson(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);

      JsonNode slot = scheduleSlot(slotId);
      assertThat(slot.get("status").asString()).isEqualTo("LIVE");
      assertThat(slot.get("roomId").asString()).isEqualTo(roomId);

      assertThat(instantOf(lobbyItem(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);
      MvcTestResult single = get(U5, roomId);
      assertThat(single).hasStatusOk();
      assertThat(instantOf(json(single).get("scheduledStartsAt"))).isEqualTo(startsAt);
    }

    @Test
    @DisplayName("시작 30분~1시간 앞(v1의 30분 창 밖, 봇 잇기 창 1시간 5분 안)의 편성으로 열면 200이고 편성표는 OPEN이다")
    void opensBeforeStart() {
      Instant startsAt = halfHourFloor().plus(Duration.ofHours(1));
      String slotId = insertSlot(startsAt, Duration.ofHours(1), EP1, EP2);

      String roomId = createScheduledRoom(slotId);

      JsonNode slot = scheduleSlot(slotId);
      assertThat(slot.get("status").asString()).isEqualTo("OPEN");
      assertThat(slot.get("roomId").asString()).isEqualTo(roomId);
      assertThat(instantOf(lobbyItem(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);
    }

    @Test
    @DisplayName("편성 ID 없이 만든 방(회원·봇)은 응답·로비·요약의 scheduledStartsAt 키가 null로 있다")
    void plainRoomCarriesNullKey() {
      String memberRoom = createA1Room(UUID.randomUUID());
      MvcTestResult botResult =
          createWithToken(TestTokens.systemAccess(bot), roomBody("봇 방", A1, EP1, EP2), Map.of());
      assertThat(botResult).hasStatusOk();
      String botRoom = json(botResult).get("roomId").asString();

      assertThat(json(botResult).has("scheduledStartsAt")).isTrue();
      assertThat(json(botResult).get("scheduledStartsAt").isNull()).isTrue();
      for (String roomId : new String[] {memberRoom, botRoom}) {
        assertThat(lobbyItem(roomId).has("scheduledStartsAt")).isTrue();
        assertThat(lobbyItem(roomId).get("scheduledStartsAt").isNull()).isTrue();
        assertThat(summaryJson(roomId).get("scheduledStartsAt").isNull()).isTrue();
        MvcTestResult single = get(U5, roomId);
        assertThat(json(single).has("scheduledStartsAt")).isTrue();
        assertThat(json(single).get("scheduledStartsAt").isNull()).isTrue();
      }
    }

    @Test
    @DisplayName(
        "편성 방은 방장 방 수 상한을 세지 않는다 — 일반 방의 방장인 봇이 편성 방을 열면 200이고 두 방 모두 열려 있으며, 그 뒤 일반 방을 또 열면"
            + " 409, 회원은 그대로 409다(cowatch-api#47)")
    void skipsHostLimitForScheduledRoom() {
      String regular = createA1BotRoom(bot);
      Instant startsAt = runningStartsAt();
      String slotId = insertSlot(startsAt, Duration.ofHours(1), EP1, EP2);

      MvcTestResult created = createScheduled(bot, slotId);

      assertThat(created).hasStatusOk();
      String scheduled = json(created).get("roomId").asString();
      assertThat(scheduled).isNotEqualTo(regular);
      assertThat(liveRoomsHostedBy(bot)).as("봇이 방장인 열린 방 둘").isEqualTo(2);
      assertThat(slotRoomUid(slotId)).isEqualTo(uidOf(scheduled));
      assertThat(instantOf(lobbyItem(scheduled).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(lobbyItem(regular).get("scheduledStartsAt").isNull()).isTrue();

      MvcTestResult third =
          createWithToken(TestTokens.systemAccess(bot), roomBody("셋째 봇 방", A1, EP1, EP2), Map.of());
      assertThat(third).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(third)).isEqualTo("host-room-limit-reached");
      assertThat(roomsCreatedBy(bot)).isEqualTo(2);

      UUID member = UUID.randomUUID();
      createA1Room(member);
      MvcTestResult memberSecond = create(member, roomBody("회원 둘째 방", A1, EP1, EP2));
      assertThat(memberSecond).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(memberSecond)).isEqualTo("host-room-limit-reached");
      assertThat(roomsCreatedBy(member)).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("거절")
  class Rejections {

    @Test
    @DisplayName("회원 토큰이 편성 ID를 실으면 403 schedule-slot-forbidden이고, 작품이 틀려도 이것이 먼저이며 아무것도 남기지 않는다")
    void rejectsMember() {
      String slotId = runningSlot();
      UUID member = UUID.randomUUID();

      MvcTestResult result = create(member, scheduledBody(EP1, EP2, slotId));
      MvcTestResult unsupported =
          create(
              member,
              """
              {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": 999,
               "episodeRange": {"startCowatchEpisodeId": 1, "endCowatchEpisodeId": 1},
               "scheduleSlotId": "%s"}
              """
                  .formatted(slotId));

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(result)).isEqualTo("schedule-slot-forbidden");
      assertThat(unsupported).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(problemType(unsupported)).isEqualTo("schedule-slot-forbidden");
      assertNothingLeft(member, slotId);
    }

    @Test
    @DisplayName("작품·회차 범위가 편성과 다르면 422 schedule-slot-mismatch이고 방 행·Redis 방을 남기지 않는다")
    void rejectsMismatch() {
      String slotId = runningSlot();

      MvcTestResult result =
          createWithToken(
              TestTokens.systemAccess(bot), scheduledBody(EP1, EP2 + 1, slotId), Map.of());

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(problemType(result)).isEqualTo("schedule-slot-mismatch");
      assertNothingLeft(bot, slotId);
      assertThat(scheduleSlot(slotId).get("status").asString()).isEqualTo("SCHEDULED");
    }

    @Test
    @DisplayName("시작 1시간 5분 전보다 이르거나 끝 시각이 지난 편성은 422 schedule-slot-not-open이고 아무것도 남기지 않는다")
    void rejectsNotOpen() {
      Instant floor = halfHourFloor();
      String early = insertSlot(floor.plus(Duration.ofHours(2)), Duration.ofHours(1), EP1, EP2);
      String over = insertSlot(floor.minus(Duration.ofHours(2)), Duration.ofHours(1), EP1, EP2);

      for (String slotId : new String[] {early, over}) {
        MvcTestResult result = createScheduled(bot, slotId);

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(problemType(result)).isEqualTo("schedule-slot-not-open");
        assertNothingLeft(bot, slotId);
      }
    }

    @Test
    @DisplayName("취소된 편성은 잇기 창 안이어도 404 schedule-slot-not-found이고 아무것도 남기지 않는다")
    void rejectsCancelledSlot() {
      String slotId = runningSlot();
      jdbc.sql("UPDATE schedule_slot SET cancelled_at = now() WHERE id = :id")
          .param("id", UUID.fromString(slotId))
          .update();

      MvcTestResult result = createScheduled(bot, slotId);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(problemType(result)).isEqualTo("schedule-slot-not-found");
      assertNothingLeft(bot, slotId);
    }

    @Test
    @DisplayName("없는 편성·모양이 틀린 편성 ID는 404 schedule-slot-not-found이고 아무것도 남기지 않는다")
    void rejectsUnknownSlot() {
      for (String slotId : new String[] {UUID.randomUUID().toString(), "not-a-slot"}) {
        MvcTestResult result = createScheduled(bot, slotId);

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(problemType(result)).isEqualTo("schedule-slot-not-found");
        assertNothingLeft(bot, null);
      }
    }

    @Test
    @DisplayName(
        "편성 ID 없는 시스템 계정 생성은 지금처럼 방장 방 수 상한(1)을 받는다 — 이미 열린 방의 방장인 봇이 일반 방을 또 열면 409"
            + " host-room-limit-reached")
    void appliesHostLimitToSystemAccount() {
      createA1BotRoom(bot);

      MvcTestResult result =
          createWithToken(TestTokens.systemAccess(bot), roomBody("둘째 봇 방", A1, EP1, EP2), Map.of());

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("host-room-limit-reached");
      assertThat(roomsCreatedBy(bot)).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("방이 끝난 뒤")
  class AfterEnd {

    @Test
    @DisplayName("빈 방(EMPTY_TIMEOUT)으로 끝나면 편성은 SCHEDULED·roomId null이고, 같은 편성으로 다시 열면 새 방으로 옮겨 간다")
    void relinksAfterEmptyTimeout() {
      String slotId = runningSlot();
      Instant startsAt = runningStartsAt();
      String first = createScheduledRoom(slotId);

      assertThat(lifecycle.end(first, "EMPTY_TIMEOUT")).isTrue();

      JsonNode ended = scheduleSlot(slotId);
      assertThat(ended.get("status").asString()).isEqualTo("SCHEDULED");
      assertThat(ended.get("roomId").isNull()).isTrue();

      String second = createScheduledRoom(slotId);

      assertThat(second).isNotEqualTo(first);
      JsonNode relinked = scheduleSlot(slotId);
      assertThat(relinked.get("status").asString()).isEqualTo("LIVE");
      assertThat(relinked.get("roomId").asString()).isEqualTo(second);
      assertThat(slotRoomUid(slotId)).isEqualTo(uidOf(second));
      assertThat(instantOf(lobbyItem(second).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(linker.scheduledStartsAt(uidOf(first))).as("옛 방은 편성이 없다").isEmpty();
      MvcTestResult old = get(U5, first);
      assertThat(json(old).get("status").asString()).isEqualTo("ENDED");
      assertThat(json(old).get("scheduledStartsAt").isNull()).isTrue();
    }

    @Test
    @DisplayName(
        "마지막 화 완료(EPISODE_COMPLETED)로 끝나면 편성은 ENDED·roomId null이고, 다시 열면 422 schedule-slot-not-open이다")
    void rejectsRelinkAfterCompletion() {
      String slotId = runningSlot();
      String first = createScheduledRoom(slotId);

      assertThat(lifecycle.end(first, "EPISODE_COMPLETED")).isTrue();

      JsonNode ended = scheduleSlot(slotId);
      assertThat(ended.get("status").asString()).isEqualTo("ENDED");
      assertThat(ended.get("roomId").isNull()).isTrue();

      MvcTestResult again = createScheduled(bot, slotId);

      assertThat(again).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(problemType(again)).isEqualTo("schedule-slot-not-open");
      assertThat(roomsCreatedBy(bot)).isEqualTo(1);
      assertThat(slotRoomUid(slotId)).isEqualTo(uidOf(first));
    }
  }

  @Nested
  @DisplayName("살아 있는 옛 방")
  class LiveOldRoom {

    @Test
    @DisplayName(
        "옛 방이 아직 LIVE인데 같은 편성으로 새 방을 열면 옛 방의 로비 항목·단건·요약 scheduledStartsAt이 바로 null이고, 편성 시작 시각을 실은"
            + " 로비 카드는 새 방 하나다")
    void clearsOldRoomOnRelink() {
      Instant startsAt = runningStartsAt();
      String slotId = insertSlot(startsAt, Duration.ofHours(1), EP1, EP2);
      String first = createScheduledRoom(slotId);
      assertThat(instantOf(lobbyItem(first).get("scheduledStartsAt"))).isEqualTo(startsAt);

      String second = createScheduledRoom(slotId);

      assertThat(second).isNotEqualTo(first);
      assertThat(slotRoomUid(slotId)).isEqualTo(uidOf(second));
      MvcTestResult old = get(U5, first);
      assertThat(old).hasStatusOk();
      assertThat(json(old).get("status").asString()).as("옛 방은 아직 열려 있다").isEqualTo("LIVE");
      assertThat(json(old).has("scheduledStartsAt")).isTrue();
      assertThat(json(old).get("scheduledStartsAt").isNull()).as("옛 방 단건").isTrue();
      assertThat(lobbyItem(first).get("scheduledStartsAt").isNull()).as("옛 방 로비 항목").isTrue();
      assertThat(summaryJson(first).get("scheduledStartsAt").isNull()).as("옛 방 요약").isTrue();
      assertThat(linker.scheduledStartsAt(uidOf(first))).as("요약 복구도 null로 읽는다").isEmpty();

      assertThat(instantOf(lobbyItem(second).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(instantOf(json(get(U5, second)).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(scheduledLobbyCards()).isEqualTo(1);
      assertThat(scheduleSlot(slotId).get("roomId").asString()).isEqualTo(second);
    }
  }

  @Nested
  @DisplayName("Redis 복구")
  class Restore {

    @Test
    @DisplayName("Redis를 비운 뒤 대조가 방째 되살려도, 요약만 되살려도 scheduledStartsAt이 남는다")
    void keepsScheduledStartsAtThroughReconcile() {
      String slotId = runningSlot();
      Instant startsAt = runningStartsAt();
      String roomId = createScheduledRoom(slotId);
      createdLongAgo(roomId);

      flushRedis();
      reconciler.reconcile();

      assertThat(redis.hasKey(info(roomId))).as("방째 되살림").isTrue();
      assertThat(instantOf(summaryJson(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(instantOf(lobbyItem(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);

      redis.opsForHash().delete(SUMMARY, roomId);
      redis.delete(RECONCILE_LOCK);
      reconciler.reconcile();

      assertThat(instantOf(summaryJson(roomId).get("scheduledStartsAt")))
          .as("요약만 되살림")
          .isEqualTo(startsAt);
    }

    @Test
    @DisplayName("Redis를 비운 뒤 단건 조회가 방을 되살려도 응답·요약에 scheduledStartsAt이 있다")
    void keepsScheduledStartsAtThroughLookupRestore() {
      String slotId = runningSlot();
      Instant startsAt = runningStartsAt();
      String roomId = createScheduledRoom(slotId);

      flushRedis();
      MvcTestResult restored = get(U5, roomId);

      assertThat(restored).hasStatusOk();
      assertThat(instantOf(json(restored).get("scheduledStartsAt"))).isEqualTo(startsAt);
      assertThat(instantOf(summaryJson(roomId).get("scheduledStartsAt"))).isEqualTo(startsAt);
    }
  }

  /** 편성 행의 OTT를 바꾼다 — 어드민이 TVING으로 넣은 운영 편성. */
  private void slotProvider(String slotId, String provider) {
    jdbc.sql("UPDATE schedule_slot SET provider = :provider WHERE id = CAST(:id AS uuid)")
        .param("provider", provider)
        .param("id", slotId)
        .update();
  }

  private static String scheduledBody(long start, long end, String slotId, String provider) {
    return """
        {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": %d,
         "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d},
         "scheduleSlotId": %s, "provider": %s}
        """
        .formatted(A1, start, end, JSON.writeValueAsString(slotId), provider);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 68 — TVING 편성에 시스템 토큰이 provider TVING·같은 범위·편성 ID로 열면 200이고 편성 room_uid가 새 방, 방 OTT"
          + " TVING이다")
  void linksTvingSlotToTvingRoom() {
    String slotId = runningSlot();
    slotProvider(slotId, "TVING");

    MvcTestResult result =
        createWithToken(
            TestTokens.systemAccess(bot), scheduledBody(EP1, EP2, slotId, "\"TVING\""), Map.of());

    assertThat(result).hasStatusOk();
    String roomId = json(result).get("roomId").asString();
    assertThat(json(result).get("provider").asString()).isEqualTo("TVING");
    assertThat(
            jdbc.sql("SELECT room_uid FROM schedule_slot WHERE id = CAST(:id AS uuid)")
                .param("id", slotId)
                .query(UUID.class)
                .single())
        .isEqualTo(uidOf(roomId));
    assertThat(scheduleSlot(slotId).get("provider").asString()).isEqualTo("TVING");
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 69 — 같은 TVING 편성에 provider 없이(넷플릭스 방) 열면 422 schedule-slot-mismatch이고 방 행·Redis 방이 없다")
  void rejectsNetflixRoomForTvingSlot() {
    String slotId = runningSlot();
    slotProvider(slotId, "TVING");
    long roomsBefore = jdbc.sql("SELECT count(*) FROM room").query(Long.class).single();

    MvcTestResult result = createScheduled(bot, slotId);

    assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(problemType(result)).isEqualTo("schedule-slot-mismatch");
    assertThat(jdbc.sql("SELECT count(*) FROM room").query(Long.class).single())
        .isEqualTo(roomsBefore);
    assertThat(redis.keys("cowatch:room:room:*:info"))
        .noneSatisfy(key -> assertThat(redis.opsForHash().get(key, "title")).isEqualTo("시계 봇 방"));
    assertThat(
            jdbc.sql("SELECT room_uid FROM schedule_slot WHERE id = CAST(:id AS uuid)")
                .param("id", slotId)
                .query(UUID.class)
                .optional())
        .isEmpty();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 67 — 편성표 조회는 provider 칸 없이 넣은 행(V28 전·옛 어드민)을 NETFLIX, 어드민 TVING 행을 TVING으로 싣는다")
  void weekCarriesSlotProvider() {
    String legacy = runningSlot();
    String tving =
        insertSlot(runningStartsAt().plus(Duration.ofHours(1)), Duration.ofHours(1), EP1, EP2);
    slotProvider(tving, "TVING");

    assertThat(scheduleSlot(legacy).get("provider").asString()).isEqualTo("NETFLIX");
    assertThat(scheduleSlot(tving).get("provider").asString()).isEqualTo("TVING");
  }
}
