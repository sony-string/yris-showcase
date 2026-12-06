package com.yris.cowatch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jwt.JWTClaimsSet;
import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.MutableClock;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleLinkResult;
import com.yris.cowatch.schedule.service.ScheduleErrorCode;
import com.yris.cowatch.schedule.service.ScheduleException;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 편성표 전 구간 — {@code stub} 프로파일(가짜 작품 A1·A2, 고정 닉네임) + 실제 표·Boot 매퍼·트랜잭션 프록시·설정 기본값(편성 마감 5분·봇 잇기 창
 * 1시간 5분·취소 마감 1시간).
 *
 * <p>시계는 옮기는 시계(수 12:10 KST에서 시작)다. 토큰 검증도 그 시계를 쓰므로 토큰은 그 시각으로 발급한다. 테스트마다 DB를 비우고 A1·A2 작품 행을 다시
 * 넣는다 — 편성표가 작품·회차를 외래키로 가리킨다.
 */
@PostgresSpringBootTest
@ActiveProfiles("stub")
@AutoConfigureMockMvc
class ScheduleIntegrationTest {

  /** 2026-10-28(수) 12:10 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T03:10:00Z");

  private static final long A1_EP1 = StubFixtures.A1_EPISODES.get(0);
  private static final long A1_EP2 = StubFixtures.A1_EPISODES.get(1);

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private CatalogStubSeeder catalogSeeder;
  @Autowired private MutableClock clock;
  @Autowired private ScheduleRoomLinker linker;
  @Autowired private TransactionTemplate transactions;

  @TestConfiguration
  static class Clocks {

    @Bean
    @Primary
    MutableClock scheduleClock() {
      return new MutableClock(NOW);
    }
  }

  @BeforeEach
  void reset() {
    clock.set(NOW);
    databaseCleaner.clear();
    catalogSeeder.seed();
  }

  /** 지금 시계로 발급한 토큰. */
  private String token(UUID user, boolean system) {
    Instant now = clock.instant();
    JWTClaimsSet.Builder claims =
        new JWTClaimsSet.Builder()
            .subject(user.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(10))));
    if (system) {
      claims.claim("kind", "SYSTEM");
    }
    return TestTokens.sign(TestTokens.LOCAL_SECRET, claims.build());
  }

  private MvcTestResult create(String token, long titleId, long start, long end, String startsAt) {
    return mvc.post()
        .uri("/v1/schedule/slots")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            """
            {"cowatchTitleId": %d,
             "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d},
             "startsAt": "%s"}
            """
                .formatted(titleId, start, end, startsAt))
        .exchange();
  }

  private MvcTestResult week() {
    return mvc.get().uri("/v1/schedule").exchange();
  }

  private MvcTestResult cancel(String token, String slotId) {
    return mvc.delete()
        .uri("/v1/schedule/slots/{slotId}", slotId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .exchange();
  }

  /** U1이 수 21:00 KST에 A1 1~2화를 넣고 편성 ID를 돌려준다. */
  private String createNinePm() {
    MvcTestResult created =
        create(
            token(StubFixtures.U1, false),
            StubFixtures.A1,
            A1_EP1,
            A1_EP2,
            "2026-10-28T21:00:00+09:00");
    assertThat(created).hasStatusOk();
    return jdbc.sql("SELECT id FROM schedule_slot WHERE cancelled_at IS NULL")
        .query(UUID.class)
        .single()
        .toString();
  }

  private static void assertProblem(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status).bodyJson().extractingPath("$.type").isEqualTo(type);
  }

  private UUID liveRoom() {
    UUID roomUid = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                              end_cowatch_episode_id, created_by, host_uid, host_version, status,
                              created_at, updated_at, created_by_system)
            VALUES (?, '편성 방', 'PUBLIC', ?, ?, ?, ?, ?, 0, 'LIVE', now(), now(), true)
            """)
        .params(roomUid, StubFixtures.A1, A1_EP1, A1_EP2, StubFixtures.U2, StubFixtures.U2)
        .update();
    return roomUid;
  }

  @Test
  @DisplayName("회원이 +09:00 시작 시각으로 넣으면 200, 끝은 러닝타임 합 뒤이고 조회에 SCHEDULED·uid·닉네임과 함께 나온다")
  void createsAndLists() {
    MvcTestResult created =
        create(
            token(StubFixtures.U1, false),
            StubFixtures.A1,
            A1_EP1,
            A1_EP2,
            "2026-10-28T21:00:00+09:00");

    assertThat(created).hasStatus(HttpStatus.OK);
    assertThat(created).bodyJson().extractingPath("$.startsAt").isEqualTo("2026-10-28T12:00:00Z");
    assertThat(created).bodyJson().extractingPath("$.endsAt").isEqualTo("2026-10-28T12:52:00Z");
    assertThat(created).bodyJson().extractingPath("$.anime.cowatchTitleId").isEqualTo(17);
    assertThat(created)
        .bodyJson()
        .extractingPath("$.episodeRange.start.season")
        .isEqualTo(StubFixtures.A1_SEASON);
    assertThat(created).bodyJson().extractingPath("$.scheduledBy.nickname").isEqualTo("민우");
    assertThat(created)
        .bodyJson()
        .extractingPath("$.scheduledBy.userId")
        .isEqualTo(StubFixtures.U1.toString());

    MvcTestResult week = week();
    assertThat(week).hasStatusOk();
    assertThat(week).bodyJson().extractingPath("$.weekStart").isEqualTo("2026-10-25T15:00:00Z");
    assertThat(week).bodyJson().extractingPath("$.slots.length()").isEqualTo(1);
    assertThat(week).bodyJson().extractingPath("$.slots[0].status").isEqualTo("SCHEDULED");
    assertThat(week)
        .bodyJson()
        .extractingPath("$.slots[0].scheduledBy.nicknameCode")
        .isEqualTo("001233");
    assertThat(week)
        .bodyJson()
        .extractingPath("$.slots[0].scheduledBy.userId")
        .isEqualTo(StubFixtures.U1.toString());
  }

  private MvcTestResult createWithProvider(
      String token, long start, long end, String startsAt, String provider) {
    return mvc.post()
        .uri("/v1/schedule/slots")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            """
            {"cowatchTitleId": %d,
             "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d},
             "startsAt": "%s", "provider": %s}
            """
                .formatted(StubFixtures.A1, start, end, startsAt, provider))
        .exchange();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 63·64 — U1이 TVING으로 A1 4127~4130을 넣으면 200·provider TVING·끝 = 시작 + 5,784초·행 TVING, U2가 provider"
          + " 없이 같은 범위를 넣으면 NETFLIX·시작 + 6,240초다")
  void schedulesByProvider() {
    MvcTestResult tving =
        createWithProvider(
            token(StubFixtures.U1, false), 4127, 4130, "2026-10-28T21:00:00+09:00", "\"TVING\"");
    MvcTestResult netflix =
        create(
            token(StubFixtures.U2, false),
            StubFixtures.A1,
            4127,
            4130,
            "2026-10-28T23:00:00+09:00");

    assertThat(tving).hasStatusOk();
    assertThat(tving).bodyJson().extractingPath("$.provider").isEqualTo("TVING");
    assertThat(tving)
        .bodyJson()
        .extractingPath("$.endsAt")
        .isEqualTo(Instant.parse("2026-10-28T12:00:00Z").plusSeconds(5_784).toString());
    assertThat(netflix).hasStatusOk();
    assertThat(netflix).bodyJson().extractingPath("$.provider").isEqualTo("NETFLIX");
    assertThat(netflix)
        .bodyJson()
        .extractingPath("$.endsAt")
        .isEqualTo(Instant.parse("2026-10-28T14:00:00Z").plusSeconds(6_240).toString());
    assertThat(
            jdbc.sql("SELECT provider FROM schedule_slot ORDER BY starts_at")
                .query(String.class)
                .list())
        .containsExactly("TVING", "NETFLIX");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].provider").isEqualTo("TVING");
  }

  @Test
  @DisplayName(
      "#66 — U1이 COUPANG_PLAY로 A1 4127~4130을 넣으면 200·provider COUPANG_PLAY·끝 = 시작 + 5,760초(쿠팡 링크 1,440초 × 4)·행"
          + " COUPANG_PLAY다")
  void schedulesCoupangPlay() {
    MvcTestResult coupangPlay =
        createWithProvider(
            token(StubFixtures.U1, false),
            4127,
            4130,
            "2026-10-28T21:00:00+09:00",
            "\"COUPANG_PLAY\"");

    assertThat(coupangPlay).hasStatusOk();
    assertThat(coupangPlay).bodyJson().extractingPath("$.provider").isEqualTo("COUPANG_PLAY");
    assertThat(coupangPlay)
        .bodyJson()
        .extractingPath("$.endsAt")
        .isEqualTo(Instant.parse("2026-10-28T12:00:00Z").plusSeconds(5_760).toString());
    assertThat(jdbc.sql("SELECT provider FROM schedule_slot").query(String.class).list())
        .containsExactly("COUPANG_PLAY");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].provider").isEqualTo("COUPANG_PLAY");
  }

  @Test
  @DisplayName("같은 회원의 두 번째는 409 slot-limit, 다른 회원이 겹치게 넣으면 409 slot-overlap, 시스템 계정은 403")
  void rejectsLimitOverlapAndSystem() {
    assertThat(
            create(
                token(StubFixtures.U1, false),
                StubFixtures.A1,
                A1_EP1,
                A1_EP2,
                "2026-10-28T21:00:00+09:00"))
        .hasStatus(HttpStatus.OK);

    assertThat(
            create(
                token(StubFixtures.U1, false),
                StubFixtures.A1,
                A1_EP1,
                A1_EP1,
                "2026-10-29T21:00:00+09:00"))
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("slot-limit");
    assertThat(
            create(
                token(StubFixtures.U2, false),
                StubFixtures.A1,
                A1_EP1,
                A1_EP1,
                "2026-10-28T21:30:00+09:00"))
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("slot-overlap");
    assertThat(
            create(
                token(StubFixtures.U2, false),
                StubFixtures.A1,
                A1_EP1,
                A1_EP1,
                "2026-10-28T22:00:00+09:00"))
        .as("끝(21:52)과 맞닿지 않는 다음 칸")
        .hasStatus(HttpStatus.OK);
    assertThat(
            create(
                token(StubFixtures.U3, true),
                StubFixtures.A1,
                A1_EP1,
                A1_EP1,
                "2026-10-29T21:00:00+09:00"))
        .hasStatus(HttpStatus.FORBIDDEN)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("system-account-forbidden");
  }

  @Test
  @DisplayName("넷플릭스 러닝타임이 없는 회차는 회차 표의 TMDB 분으로 끝 시각을 셈하고, 그것도 없으면 422 episode-range-invalid")
  void fallsBackToTmdbMinutes() {
    long a2Ep3 = StubFixtures.A2_EPISODES.get(2);
    assertThat(
            create(
                token(StubFixtures.U1, false),
                StubFixtures.A2,
                a2Ep3,
                a2Ep3,
                "2026-10-28T21:00:00+09:00"))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("episode-range-invalid");

    jdbc.sql("UPDATE cowatch_episode SET tmdb_runtime_min = 24 WHERE id = ?").param(a2Ep3).update();

    MvcTestResult created =
        create(
            token(StubFixtures.U1, false),
            StubFixtures.A2,
            a2Ep3,
            a2Ep3,
            "2026-10-28T21:00:00+09:00");
    assertThat(created).hasStatus(HttpStatus.OK);
    assertThat(created).bodyJson().extractingPath("$.endsAt").isEqualTo("2026-10-28T12:24:00Z");
  }

  @Test
  @DisplayName(
      "방 잇기 — 호출자 트랜잭션이 없으면 거부, 이으면 OPEN·시작 뒤 LIVE·빈 방으로 끝나면 SCHEDULED·마지막 화 완료로 끝나면 ENDED, 다음 주"
          + " 월요일엔 사라진다")
  void linksRoomAndDerivesStatus() {
    MvcTestResult created =
        create(
            token(StubFixtures.U1, false),
            StubFixtures.A1,
            A1_EP1,
            A1_EP2,
            "2026-10-28T21:00:00+09:00");
    assertThat(created).hasStatus(HttpStatus.OK);
    String slotId = jdbc.sql("SELECT id FROM schedule_slot").query(UUID.class).single().toString();
    UUID room = liveRoom();

    assertThatThrownBy(
            () -> linker.link(slotId, StubFixtures.A1, A1_EP1, A1_EP2, OttProvider.NETFLIX, room))
        .as("호출자 트랜잭션 필수")
        .isInstanceOf(IllegalTransactionStateException.class);

    clock.set(Instant.parse("2026-10-28T11:30:00Z"));
    ScheduleLinkResult linked =
        transactions.execute(
            status ->
                linker.link(slotId, StubFixtures.A1, A1_EP1, A1_EP2, OttProvider.NETFLIX, room));
    Instant startsAt = linked.startsAt();
    assertThat(startsAt).isEqualTo(Instant.parse("2026-10-28T12:00:00Z"));
    assertThat(linked.previousRoomUid()).as("처음 잇는 편성").isNull();
    assertThat(linker.scheduledStartsAt(room)).contains(startsAt);

    String roomId = "r_" + room.toString().replace("-", "");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].status").isEqualTo("OPEN");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].roomId").isEqualTo(roomId);

    clock.set(Instant.parse("2026-10-28T12:10:00Z"));
    assertThat(week()).bodyJson().extractingPath("$.slots[0].status").isEqualTo("LIVE");

    jdbc.sql(
            """
            UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT', ended_at = now(),
                            updated_at = now()
             WHERE room_uid = ?
            """)
        .param(room)
        .update();
    assertThat(week())
        .as("빈 방으로 끝난 방 — 끝 시각 전이면 예정")
        .bodyJson()
        .extractingPath("$.slots[0].status")
        .isEqualTo("SCHEDULED");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].roomId").isNull();

    jdbc.sql("UPDATE room SET end_reason = 'EPISODE_COMPLETED' WHERE room_uid = ?")
        .param(room)
        .update();
    assertThat(week())
        .as("마지막 화 완료로 끝난 방 — 끝 시각 전이어도 끝")
        .bodyJson()
        .extractingPath("$.slots[0].status")
        .isEqualTo("ENDED");
    assertThat(week()).bodyJson().extractingPath("$.slots[0].roomId").isNull();

    clock.set(Instant.parse("2026-11-01T15:05:00Z"));
    assertThat(week()).bodyJson().extractingPath("$.weekStart").isEqualTo("2026-11-01T15:00:00Z");
    assertThat(week()).bodyJson().extractingPath("$.slots.length()").isEqualTo(0);
  }

  @Test
  @DisplayName(
      "회원 취소 — 남의 편성 403 slot-not-owner, 시스템 계정 403, UUID 꼴 아님 404, 내 편성 200·빈 본문, 그 뒤 조회에서 빠지고 다시 취소하면 404,"
          + " 같은 주에 다시 편성할 수 있다")
  void cancelsEndToEnd() {
    String slotId = createNinePm();

    assertProblem(
        cancel(token(StubFixtures.U2, false), slotId), HttpStatus.FORBIDDEN, "slot-not-owner");
    assertProblem(
        cancel(token(StubFixtures.U1, true), slotId),
        HttpStatus.FORBIDDEN,
        "system-account-forbidden");
    assertProblem(
        cancel(token(StubFixtures.U1, false), "not-a-uuid"),
        HttpStatus.NOT_FOUND,
        "schedule-slot-not-found");
    assertThat(week()).bodyJson().extractingPath("$.slots.length()").isEqualTo(1);

    MvcTestResult cancelled = cancel(token(StubFixtures.U1, false), slotId);
    assertThat(cancelled).hasStatusOk();
    assertThat(cancelled).body().isEmpty();
    assertThat(
            jdbc.sql("SELECT cancelled_at = updated_at FROM schedule_slot WHERE id = ?")
                .param(UUID.fromString(slotId))
                .query(Boolean.class)
                .single())
        .as("행은 남고 취소 시각을 채운다")
        .isTrue();

    assertThat(week()).bodyJson().extractingPath("$.slots.length()").isEqualTo(0);
    assertProblem(
        cancel(token(StubFixtures.U1, false), slotId),
        HttpStatus.NOT_FOUND,
        "schedule-slot-not-found");

    assertThat(
            create(
                token(StubFixtures.U1, false),
                StubFixtures.A1,
                A1_EP1,
                A1_EP2,
                "2026-10-28T21:00:00+09:00"))
        .as("같은 주·같은 시간에 다시 편성")
        .hasStatusOk();
    assertThat(week()).bodyJson().extractingPath("$.slots.length()").isEqualTo(1);
  }

  @Test
  @DisplayName("취소된 편성은 봇 잇기 창 안이어도 이을 수 없다 — 404 schedule-slot-not-found")
  void cancelledSlotIsNotLinkable() {
    String slotId = createNinePm();
    assertThat(cancel(token(StubFixtures.U1, false), slotId)).hasStatusOk();
    UUID room = liveRoom();

    clock.set(Instant.parse("2026-10-28T11:30:00Z"));
    assertThatThrownBy(
            () ->
                transactions.execute(
                    status ->
                        linker.link(
                            slotId, StubFixtures.A1, A1_EP1, A1_EP2, OttProvider.NETFLIX, room)))
        .isInstanceOfSatisfying(
            ScheduleException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
    assertThat(linker.scheduledStartsAt(room)).isEmpty();
  }

  @Test
  @DisplayName("취소 마감 — 시작 1시간 전 1초 전까지는 200, 정확히 시작 1시간 전이면 409 slot-cancel-closed")
  void closesCancelAnHourBefore() {
    String slotId = createNinePm();

    clock.set(Instant.parse("2026-10-28T11:00:00Z"));
    assertProblem(
        cancel(token(StubFixtures.U1, false), slotId), HttpStatus.CONFLICT, "slot-cancel-closed");

    clock.set(Instant.parse("2026-10-28T10:59:59Z"));
    assertThat(cancel(token(StubFixtures.U1, false), slotId)).hasStatusOk();
  }

  @Test
  @DisplayName(
      "봇 잇기 창은 시작 1시간 5분 전부터 — 1초 전이면 422 schedule-slot-not-open, 정각이면 잇고, 방이 이어진 편성은 취소 마감 전이어도"
          + " 409 slot-cancel-closed(방이 끝나도 같다)")
  void opensLinkWindowSixtyFiveMinutesBefore() {
    String slotId = createNinePm();
    UUID room = liveRoom();

    clock.set(Instant.parse("2026-10-28T10:54:59Z"));
    assertThatThrownBy(
            () ->
                transactions.execute(
                    status ->
                        linker.link(
                            slotId, StubFixtures.A1, A1_EP1, A1_EP2, OttProvider.NETFLIX, room)))
        .isInstanceOfSatisfying(
            ScheduleException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SCHEDULE_SLOT_NOT_OPEN));

    clock.set(Instant.parse("2026-10-28T10:55:00Z"));
    ScheduleLinkResult linked =
        transactions.execute(
            status ->
                linker.link(slotId, StubFixtures.A1, A1_EP1, A1_EP2, OttProvider.NETFLIX, room));
    assertThat(linked.startsAt()).isEqualTo(Instant.parse("2026-10-28T12:00:00Z"));
    assertThat(week()).bodyJson().extractingPath("$.slots[0].status").isEqualTo("OPEN");

    assertProblem(
        cancel(token(StubFixtures.U1, false), slotId), HttpStatus.CONFLICT, "slot-cancel-closed");
    jdbc.sql(
            """
            UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT', ended_at = now(),
                            updated_at = now()
             WHERE room_uid = ?
            """)
        .param(room)
        .update();
    assertProblem(
        cancel(token(StubFixtures.U1, false), slotId), HttpStatus.CONFLICT, "slot-cancel-closed");
  }
}
