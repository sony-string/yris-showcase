package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import com.yris.admin.cowatchbot.service.ScheduledBotSettings;
import com.yris.admin.cowatchschedule.service.CowatchScheduleDispatchJob;
import com.yris.admin.cowatchschedule.service.ScheduleDispatchStore;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.testsupport.CowatchTvingLinks;
import com.yris.admin.testsupport.MutableClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * 같이보기 편성 실행(편성표 ④ — cowatch-bot#6) — 차지 행의 한 번만 실행, 띄우기·되살리기·정리 흐름.
 *
 * <p>시계 봇 IT 와 같은 컨텍스트(감독·core 목, 시계 고정, 계정 A·B·C, 작품 T)를 쓰려고 이 패키지에 둔다. 편성 표는 형제 cowatch-api
 * 마이그레이션(V21 {@code schedule_slot})으로 선다. 예약 주기는 꺼져 있고 케이스가 {@link
 * CowatchScheduleDispatchJob#dispatch()}를 직접 부른다.
 *
 * <p>편성 S: T S1E1~S1E8, 17:30~18:00 KST(08:30~09:00Z). 지금(08:00Z)은 시작 30분 전 — 문(시작 1시간 전, {@code
 * open-lead} 기본값)은 30분 전에 열렸다. 편성 시작은 30분 단위다(표 CHECK).
 */
class CowatchScheduleDispatchIT extends CowatchBotIntegrationTest {

  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID SLOT_2 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b");
  private static final Instant STARTS = NOW.plus(Duration.ofMinutes(30));
  private static final Instant ENDS = NOW.plus(Duration.ofMinutes(60));

  @Autowired CowatchScheduleDispatchJob job;
  @Autowired ScheduleDispatchStore store;

  @BeforeEach
  void stubSupervisorCreate() {
    createScheduledAccepts(X);
  }

  private MutableClock testClock() {
    return (MutableClock) clock;
  }

  /** 편성 한 칸 — 운영 편성({@code scheduled_by} NULL). */
  private void insertSlot(UUID id, Instant startsAt, Instant endsAt, long start, long end) {
    cowatchDb
        .sql(
            """
            INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                       start_cowatch_episode_id, end_cowatch_episode_id,
                                       created_at, updated_at)
            VALUES (:id, :week, :starts, :ends, :title, :start, :end, :at, :at)
            """)
        .param("id", id)
        .param("week", Timestamp.from(Instant.parse("2026-10-18T15:00:00Z")))
        .param("starts", Timestamp.from(startsAt))
        .param("ends", Timestamp.from(endsAt))
        .param("title", T)
        .param("start", start)
        .param("end", end)
        .param("at", Timestamp.from(NOW.minus(Duration.ofDays(1))))
        .update();
  }

  private void insertSlotS() {
    insertSlot(SLOT, STARTS, ENDS, T_S1E1, T_S1E8);
  }

  /** 편성 취소 — cowatch-api·어드민이 하는 것과 같이 {@code cancelled_at}만 채운다. */
  private void cancel(UUID id) {
    cowatchDb
        .sql("UPDATE schedule_slot SET cancelled_at = :at, updated_at = :at WHERE id = :id")
        .param("at", Timestamp.from(testClock().instant()))
        .param("id", id)
        .update();
  }

  /** 감독 편성 봇 추가 202 — 받은 계정·설정(schedule 포함)으로 그 봇을 만들고 {@code OPENING}. */
  private void createScheduledAccepts(UUID botId) {
    when(supervisor.createScheduledBot(any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              UUID account = invocation.getArgument(0);
              ScheduledBotSettings settings = invocation.getArgument(2);
              return accepted(
                  botJson(botId, account, objectMapper.writeValueAsString(settings), RUN_OPENING));
            });
  }

  /** 편성 봇 원문 — schedule 칸을 실은 설정. */
  private String scheduledBot(UUID botId, UUID account, String run) {
    String settings =
        """
        {"cowatchTitleId":3,"startCowatchEpisodeId":49,"endCowatchEpisodeId":56,
         "roomTitle":"[17:30 편성] 진격의 거인 1~8화","reopenAfterFinal":false,"endTrimSec":0,
         "waitNotice":{"leadSec":60,"nextEpisodeText":"","finalEpisodeText":""},
         "schedule":{"slotId":"%s","startsAt":"2026-10-21T08:30:00Z","endsAt":"2026-10-21T09:00:00Z",
                     "joinNoticeText":"{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!"}}
        """
            .formatted(SLOT);
    return botJson(botId, account, settings, run);
  }

  private Map<String, Object> claimRow(UUID slotId) {
    return adminDb
        .sql(
            """
            SELECT bot_id, account_uid, instance_id, attempt, finished_at
              FROM cowatch_schedule_dispatch WHERE slot_id = :slotId
            """)
        .param("slotId", slotId)
        .query()
        .singleRow();
  }

  private long claimCount() {
    return adminDb.sql("SELECT count(*) FROM cowatch_schedule_dispatch").query(Long.class).single();
  }

  private ScheduledBotSettings sentSettings() {
    ArgumentCaptor<ScheduledBotSettings> captor =
        ArgumentCaptor.forClass(ScheduledBotSettings.class);
    verify(supervisor).createScheduledBot(any(), any(), captor.capture(), any());
    return captor.getValue();
  }

  /** 처음 띄우기 — 계정 C(지우지 않은 시스템 계정 중 최신)로 봇 X. */
  private void openSlotS() {
    insertSlotS();
    listing();
    coreIssues();
    job.dispatch();
  }

  @Test
  @DisplayName("동시 차지 둘 — INSERT … ON CONFLICT DO NOTHING 은 하나만 이긴다, 같은 횟수의 다시 차지도 하나만")
  void concurrentClaimsOneWins() throws Exception {
    List<Boolean> claims = race(() -> store.claim(SLOT, A, NOW), () -> store.claim(SLOT, B, NOW));

    assertThat(claims).containsExactlyInAnyOrder(true, false);
    assertThat(claimRow(SLOT)).containsEntry("attempt", 1);

    Instant later = NOW.plus(Duration.ofMinutes(2));
    Instant leaseBefore = later.minusSeconds(40);
    List<Boolean> retakes =
        race(
            () -> store.retake(SLOT, 1, A, later, leaseBefore),
            () -> store.retake(SLOT, 1, B, later, leaseBefore));

    assertThat(retakes).containsExactlyInAnyOrder(true, false);
    assertThat(claimRow(SLOT)).containsEntry("attempt", 2);
    // 막 차지한 행은 다시 차지되지 않는다(40초 안).
    assertThat(store.retake(SLOT, 2, C, later.plusSeconds(10), later.minusSeconds(30))).isFalse();
  }

  private List<Boolean> race(Callable<Boolean> first, Callable<Boolean> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CountDownLatch start = new CountDownLatch(1);
      Future<Boolean> a =
          pool.submit(
              () -> {
                start.await();
                return first.call();
              });
      Future<Boolean> b =
          pool.submit(
              () -> {
                start.await();
                return second.call();
              });
      start.countDown();
      return List.of(a.get(), b.get());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName(
      "띄우기 — 계정 C·첫 RT·편성 봇 추가(제목·범위·schedule·actor system:schedule) → 차지 행 attempt 1·봇 X·감사 create")
  void opensDueSlot() {
    openSlotS();

    verify(coreTokenClient).issue(C);
    verify(supervisor).createScheduledBot(eq(C), eq(RT1), any(), eq("system:schedule"));
    ScheduledBotSettings sent = sentSettings();
    assertThat(sent.roomTitle()).isEqualTo("[17:30 편성] 진격의 거인 1~8화");
    assertThat(sent.startCowatchEpisodeId()).isEqualTo(T_S1E1);
    assertThat(sent.endCowatchEpisodeId()).isEqualTo(T_S1E8);
    assertThat(sent.reopenAfterFinal()).isFalse();
    assertThat(sent.endTrimSec()).isZero();
    assertThat(sent.waitNotice().nextEpisodeText()).isEmpty();
    assertThat(sent.schedule())
        .isEqualTo(
            new ScheduledBotSettings.Schedule(
                SLOT.toString(),
                "2026-10-21T08:30:00Z",
                "2026-10-21T09:00:00Z",
                "{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!"));
    assertThat(claimRow(SLOT))
        .containsEntry("bot_id", X)
        .containsEntry("account_uid", C)
        .containsEntry("instance_id", INSTANCE)
        .containsEntry("attempt", 1)
        .containsEntry("finished_at", null);
    Map<String, Object> audit = lastAudit();
    assertThat(audit)
        .containsEntry("action", CowatchBotAuditActions.CREATE)
        .containsEntry("actor_name", "system:schedule")
        .containsEntry("target_label", C.toString());
    assertThat(lastAuditDetail().path("slotId").asString()).isEqualTo(SLOT.toString());
  }

  @Test
  @DisplayName("같은 편성을 다시 돌려도(같은 분·다음 분) 봇은 하나 — 도는 봇은 둔다")
  void opensOnlyOnce() {
    openSlotS();
    listing(scheduledBot(X, C, RUN_OPENING));

    job.dispatch();
    testClock().advance(Duration.ofMinutes(1));
    job.dispatch();

    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
    verify(supervisor, never()).deleteBot(any());
    assertThat(claimCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("5초마다 돌아도 봇은 하나 — 1분 동안 12번 더 돌려도 감독 추가는 한 번, 차지 행 하나")
  void fiveSecondRunsOpenOnce() {
    openSlotS();
    listing(scheduledBot(X, C, RUN_OPENING));

    for (int run = 0; run < 12; run++) {
      testClock().advance(Duration.ofSeconds(5));
      job.dispatch();
    }

    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
    verify(supervisor, never()).deleteBot(any());
    assertThat(claimCount()).isEqualTo(1);
    assertThat(claimRow(SLOT)).containsEntry("bot_id", X).containsEntry("attempt", 1);
  }

  @Test
  @DisplayName("감독 추가가 실패하면 5초 뒤 실행들은 다시 하지 않고(차지 40초) 40초가 지난 실행이 attempt 2로 다시 한다")
  void failedLaunchWaitsForLease() {
    insertSlotS();
    listing();
    coreIssues();
    when(supervisor.createScheduledBot(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.UNAVAILABLE));

    job.dispatch();

    assertThat(claimRow(SLOT)).containsEntry("bot_id", null).containsEntry("attempt", 1);
    for (int run = 0; run < 7; run++) {
      testClock().advance(Duration.ofSeconds(5));
      job.dispatch();
    }
    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
    assertThat(claimRow(SLOT)).containsEntry("attempt", 1);

    createScheduledAccepts(X);
    testClock().advance(Duration.ofSeconds(5));
    job.dispatch();

    verify(supervisor, times(2)).createScheduledBot(any(), any(), any(), any());
    assertThat(claimRow(SLOT)).containsEntry("bot_id", X).containsEntry("attempt", 2);
  }

  @Test
  @DisplayName("문이 아직 안 열린 편성(시작 1시간 30분 전)만 있으면 감독을 부르지 않는다 — 정확히 1시간 전 실행이 띄운다")
  void notYetDue() {
    insertSlot(
        SLOT, NOW.plus(Duration.ofMinutes(90)), NOW.plus(Duration.ofMinutes(120)), T_S1E1, T_S1E8);

    job.dispatch();

    verifyNoInteractions(supervisor, coreTokenClient);
    assertThat(claimCount()).isZero();

    listing();
    coreIssues();
    testClock().advance(Duration.ofMinutes(29));
    job.dispatch();

    verifyNoInteractions(coreTokenClient);
    assertThat(claimCount()).isZero();

    testClock().advance(Duration.ofMinutes(1));
    job.dispatch();

    verify(supervisor).createScheduledBot(eq(C), eq(RT1), any(), eq("system:schedule"));
    assertThat(sentSettings().roomTitle()).isEqualTo("[18:30 편성] 진격의 거인 1~8화");
    assertThat(claimRow(SLOT)).containsEntry("bot_id", X).containsEntry("attempt", 1);
  }

  @Test
  @DisplayName("시작 1시간이 안 남은 때(30분 전) 넣은 편성은 바로 다음 실행에 띄운다")
  void insertedWithinLeadOpensOnNextRun() {
    job.dispatch();
    verifyNoInteractions(supervisor, coreTokenClient);

    insertSlotS();
    listing();
    coreIssues();
    testClock().advance(Duration.ofMinutes(1));
    job.dispatch();

    verify(supervisor).createScheduledBot(eq(C), eq(RT1), any(), eq("system:schedule"));
    assertThat(sentSettings().roomTitle()).isEqualTo("[17:30 편성] 진격의 거인 1~8화");
    assertThat(sentSettings().schedule().startsAt()).isEqualTo("2026-10-21T08:30:00Z");
    assertThat(claimRow(SLOT)).containsEntry("bot_id", X).containsEntry("attempt", 1);
  }

  @Test
  @DisplayName("취소된 편성은 문이 열려 있어도 띄우지 않는다 — 감독도 부르지 않는다")
  void cancelledSlotNeverOpens() {
    insertSlotS();
    cancel(SLOT);

    job.dispatch();

    verifyNoInteractions(supervisor, coreTokenClient);
    assertThat(claimCount()).isZero();
  }

  @Test
  @DisplayName("봇이 도는 편성이 취소되면 사라진 편성처럼 끄고 지운 뒤 차지를 끝낸다 — 다시 띄우지 않는다")
  void cancelledSlotStopsItsBot() {
    openSlotS();
    cancel(SLOT);
    testClock().advance(Duration.ofMinutes(2));
    listing(scheduledBot(X, C, RUN_RUNNING));
    when(supervisor.stopBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("ADMIN"))));
    when(supervisor.deleteBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("ADMIN"))));

    job.dispatch();

    verify(supervisor).stopBot(X);
    verify(supervisor).deleteBot(X);
    assertThat(claimRow(SLOT).get("finished_at")).isNotNull();

    listing();
    testClock().advance(Duration.ofMinutes(1));
    job.dispatch();

    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
  }

  @Test
  @DisplayName("빈 계정이 없으면(꺼진 봇이 쥔 계정 포함) 차지 행을 만들지 않는다")
  void noFreeAccount() {
    insertSlotS();
    listing(
        botJson(X, A, SETTINGS_S, runOff("ADMIN")),
        botJson(Y, B, SETTINGS_S, RUN_RUNNING),
        botJson(Z, C, SETTINGS_S, runOff("CRASHED")));

    job.dispatch();

    assertThat(claimCount()).isZero();
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName("되살리기 — 편성 시간 안에 봇이 죽으면 꺼진 옛 봇을 지우고(계정 반납) 다시 차지(attempt 2)해 새 봇 Y")
  void revivesCrashedBot() {
    openSlotS();
    testClock().advance(Duration.ofMinutes(2));
    listing(scheduledBot(X, C, runOff("CRASHED")));
    when(supervisor.deleteBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("CRASHED"))));
    createScheduledAccepts(Y);

    job.dispatch();

    verify(supervisor).deleteBot(X);
    verify(supervisor, times(2)).createScheduledBot(eq(C), eq(RT1), any(), eq("system:schedule"));
    assertThat(claimRow(SLOT)).containsEntry("bot_id", Y).containsEntry("attempt", 2);
    assertThat(auditCount(CowatchBotAuditActions.DELETE)).isEqualTo(1);
    assertThat(auditCount(CowatchBotAuditActions.CREATE)).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "되살리기 중 옛 봇 지우기가 실패하면 차지(attempt 2)만 남고 옛 봇 번호를 들고 있다 — 다음 실행이 다시 지우고 새 봇(attempt 3)")
  void reviveRetriesAfterDeleteFailure() {
    openSlotS();
    testClock().advance(Duration.ofMinutes(2));
    listing(scheduledBot(X, C, runOff("CRASHED")));
    when(supervisor.deleteBot(X)).thenReturn(Reply.of(Outcome.UNAVAILABLE));

    job.dispatch();

    assertThat(claimRow(SLOT))
        .containsEntry("bot_id", X)
        .containsEntry("attempt", 2)
        .containsEntry("instance_id", null);
    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());

    testClock().advance(Duration.ofMinutes(1));
    when(supervisor.deleteBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("CRASHED"))));
    createScheduledAccepts(Y);

    job.dispatch();

    verify(supervisor, times(2)).deleteBot(X);
    verify(supervisor, times(2)).createScheduledBot(any(), any(), any(), any());
    assertThat(claimRow(SLOT))
        .containsEntry("bot_id", Y)
        .containsEntry("attempt", 3)
        .containsEntry("instance_id", INSTANCE);
  }

  @Test
  @DisplayName("감독이 다시 떠 봇이 사라졌으면(instanceId 바뀜) 지울 것 없이 새 봇")
  void revivesAfterSupervisorRestart() {
    openSlotS();
    testClock().advance(Duration.ofMinutes(2));
    when(supervisor.listBots()).thenReturn(Reply.ok(new BotsPage("sup-new", STARTED, List.of())));
    createScheduledAccepts(Y);

    job.dispatch();

    verify(supervisor, never()).deleteBot(any());
    verify(supervisor, times(2)).createScheduledBot(any(), any(), any(), any());
    assertThat(claimRow(SLOT)).containsEntry("bot_id", Y).containsEntry("attempt", 2);
  }

  @Test
  @DisplayName("운영자가 끈 봇(ADMIN)은 되살리지 않는다 — 끝 시각이 지나면 지워 계정을 돌려준다")
  void adminStopNotRevived() {
    openSlotS();
    testClock().advance(Duration.ofMinutes(2));
    listing(scheduledBot(X, C, runOff("ADMIN")));

    job.dispatch();

    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
    verify(supervisor, never()).deleteBot(any());

    testClock().setInstant(ENDS);
    when(supervisor.deleteBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("ADMIN"))));
    job.dispatch();

    verify(supervisor).deleteBot(X);
    assertThat(claimRow(SLOT).get("finished_at")).isNotNull();
  }

  @Test
  @DisplayName("마지막 화를 마친 봇은 지우고 끝 — 끝난 편성은 다시 띄우지 않는다")
  void cleansUpAfterFinalEpisode() {
    openSlotS();
    testClock().advance(Duration.ofMinutes(40));
    listing(scheduledBot(X, C, runOff("FINAL_EPISODE_ENDED")));
    when(supervisor.deleteBot(X))
        .thenReturn(accepted(scheduledBot(X, C, runOff("FINAL_EPISODE_ENDED"))));

    job.dispatch();
    listing();
    job.dispatch();

    verify(supervisor, times(1)).deleteBot(X);
    verify(supervisor, times(1)).createScheduledBot(any(), any(), any(), any());
    assertThat(claimRow(SLOT).get("finished_at")).isNotNull();
  }

  @Test
  @DisplayName("끝 시각 + 30분이 지나도 돌면 끄고 지운다(감사 stop·delete)")
  void stopsOvertimeBot() {
    openSlotS();
    testClock().setInstant(ENDS.plus(Duration.ofMinutes(30)));
    listing(scheduledBot(X, C, RUN_RUNNING));
    when(supervisor.stopBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("ADMIN"))));
    when(supervisor.deleteBot(X)).thenReturn(accepted(scheduledBot(X, C, runOff("ADMIN"))));

    job.dispatch();

    verify(supervisor).stopBot(X);
    verify(supervisor).deleteBot(X);
    assertThat(claimRow(SLOT).get("finished_at")).isNotNull();
    assertThat(auditCount(CowatchBotAuditActions.STOP)).isEqualTo(1);
  }

  @Test
  @DisplayName("앞 편성이 도는 중 다음 편성 문이 열리면 다른 빈 계정으로 하나 더 띄운다")
  void nextSlotWhilePreviousRuns() {
    openSlotS();
    insertSlot(SLOT_2, ENDS, ENDS.plus(Duration.ofMinutes(30)), T_S2E1, T_S2E1);
    testClock().setInstant(ENDS.minus(Duration.ofMinutes(10)));
    listing(scheduledBot(X, C, RUN_RUNNING));
    createScheduledAccepts(Y);

    job.dispatch();

    verify(supervisor).createScheduledBot(eq(B), eq(RT1), any(), eq("system:schedule"));
    assertThat(claimRow(SLOT_2)).containsEntry("bot_id", Y).containsEntry("account_uid", B);
  }

  @Test
  @DisplayName("어드민 상세 응답에 schedule 칸이 없다 — 감독 settings.schedule 은 읽고 버린다(화면 strictObject)")
  void adminDetailHidesSchedule() {
    detailing(X, scheduledBot(X, C, RUN_OPENING));

    HttpReply reply = admin("GET", "/v1/cowatch-bots/" + X, null);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    JsonNode settings = reply.path("settings");
    assertThat(settings.path("roomTitle").asString()).isEqualTo("[17:30 편성] 진격의 거인 1~8화");
    assertThat(reply.raw()).doesNotContain("schedule").doesNotContain("joinNoticeText");
  }

  @Test
  @DisplayName(
      "A51 — TVING 편성 칸은 감독 POST /bots settings.provider TVING + schedule, NETFLIX 칸은 NETFLIX")
  void passesSlotProvider() {
    for (long episode = T_S1E1; episode <= T_S1E8; episode++) {
      CowatchTvingLinks.insert(cowatchDb, T, episode, "E0033000%02d".formatted(episode - 48), 1440);
    }
    insertSlotS();
    cowatchDb
        .sql("UPDATE schedule_slot SET provider = 'TVING' WHERE id = :id")
        .param("id", SLOT)
        .update();
    listing();
    coreIssues();

    job.dispatch();

    ScheduledBotSettings sent = sentSettings();
    assertThat(sent.provider()).isEqualTo(Provider.TVING);
    assertThat(sent.schedule().slotId()).isEqualTo(SLOT.toString());
  }

  @Test
  @DisplayName("A51 — NETFLIX 편성 칸(옛 행 DEFAULT)은 settings.provider NETFLIX")
  void passesNetflixProvider() {
    openSlotS();

    assertThat(sentSettings().provider()).isEqualTo(Provider.NETFLIX);
  }

  @Test
  @DisplayName("A51 — TVING 칸인데 시작 회차 TVING 링크를 뗐으면 설정 검사에 걸려 봇을 띄우지 않는다")
  void skipsTvingSlotWithoutStartLink() {
    for (long episode = T_S1E1 + 1; episode <= T_S1E8; episode++) {
      CowatchTvingLinks.insert(cowatchDb, T, episode, "E0033000%02d".formatted(episode - 48), 1440);
    }
    insertSlotS();
    cowatchDb
        .sql("UPDATE schedule_slot SET provider = 'TVING' WHERE id = :id")
        .param("id", SLOT)
        .update();
    listing();
    coreIssues();

    job.dispatch();

    verify(supervisor, never()).createScheduledBot(any(), any(), any(), any());
  }
}
