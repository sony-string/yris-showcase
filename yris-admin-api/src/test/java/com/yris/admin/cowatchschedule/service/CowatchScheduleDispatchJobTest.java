package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.common.config.CowatchBotProperties;
import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.cowatchbot.service.BotAccountStore;
import com.yris.admin.cowatchbot.service.BotSupervisorClient;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Accepted;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CoreSystemTokenClient;
import com.yris.admin.cowatchbot.service.ScheduledBotSettings;
import com.yris.admin.cowatchbot.service.SystemTokenOutcome;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.json.JsonMapper;

/** 편성 실행 한 번의 흐름 — 감독·core 를 부르기 전에 끊기는 갈래와 띄우기 순서. DB·감독 실물 흐름은 통합 테스트가 본다. */
class CowatchScheduleDispatchJobTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Instant NOW = Instant.parse("2026-10-28T11:50:00Z");
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID BOT = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e6f");
  private static final UUID A = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07");
  private static final UUID B = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d08");
  private static final DispatchSlot DUE =
      new DispatchSlot(
          SLOT,
          Instant.parse("2026-10-28T12:00:00Z"),
          Instant.parse("2026-10-28T13:00:00Z"),
          7,
          70,
          72);
  private static final ScheduledBotSettings SETTINGS =
      new ScheduledBotSettings(
          7,
          70,
          72,
          "[21:00 편성] 장송의 프리렌 1~3화",
          false,
          0,
          ScheduleBotSettingsFactory.NO_WAIT_NOTICE,
          new ScheduledBotSettings.Schedule(SLOT.toString(), "s", "e", "j"),
          Provider.NETFLIX);

  private final ScheduleSlotReader slotReader = mock(ScheduleSlotReader.class);
  private final ScheduleDispatchStore store = mock(ScheduleDispatchStore.class);
  private final ScheduleBotSettingsFactory settingsFactory = mock(ScheduleBotSettingsFactory.class);
  private final BotSupervisorClient supervisor = mock(BotSupervisorClient.class);
  private final CoreSystemTokenClient core = mock(CoreSystemTokenClient.class);
  private final BotAccountStore accountStore = mock(BotAccountStore.class);
  private final ScheduleBotAudit audit = mock(ScheduleBotAudit.class);

  private CowatchScheduleDispatchJob job(String supervisorUrl) {
    return new CowatchScheduleDispatchJob(
        new CowatchBotProperties(new CowatchBotProperties.Supervisor(supervisorUrl, "token")),
        new CowatchScheduleProperties(Duration.ofHours(1), null, null),
        slotReader,
        store,
        settingsFactory,
        supervisor,
        core,
        accountStore,
        audit,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private CowatchScheduleDispatchJob job() {
    return job("http://supervisor.local");
  }

  private void listing(String... bots) {
    when(supervisor.listBots())
        .thenReturn(
            Reply.ok(
                new BotsPage(
                    "sup-1",
                    "2026-10-28T00:00:00.000Z",
                    Arrays.stream(bots).map(JSON::readTree).toList())));
  }

  private static BotAccountStore.Account account(UUID uid) {
    return new BotAccountStore.Account(null, uid, "봇", 1, NOW);
  }

  @BeforeEach
  void dueSlot() {
    when(slotReader.open(NOW, Duration.ofHours(1))).thenReturn(List.of(DUE));
    when(slotReader.byIds(any())).thenReturn(List.of());
    when(store.claims(any())).thenReturn(Map.of());
    when(settingsFactory.build(DUE)).thenReturn(SETTINGS);
    when(accountStore.listActive()).thenReturn(List.of(account(A), account(B)));
  }

  @Test
  @DisplayName("감독 설정이 비면 아무것도 읽지도 부르지도 않는다")
  void unconfigured() {
    assertThat(job("").dispatch()).isZero();
    verifyNoInteractions(slotReader, store, supervisor, core);
  }

  @Test
  @DisplayName("문이 열린 편성도 끝나지 않은 차지도 없으면 감독을 부르지 않는다")
  void nothingToDo() {
    when(slotReader.open(any(), any())).thenReturn(List.of());

    assertThat(job().dispatch()).isZero();
    verifyNoInteractions(supervisor, core);
  }

  @Test
  @DisplayName("편성 읽기가 실패하면 WARN 뒤 건너뛴다 — 감독·차지 0회")
  void readFailure() {
    when(slotReader.open(any(), any())).thenThrow(new DataAccessResourceFailureException("down"));

    assertThat(job().dispatch()).isZero();
    verifyNoInteractions(supervisor, core);
    verify(store, never()).claim(any(), any(), any());
  }

  @Test
  @DisplayName("감독 목록을 못 읽으면 차지하지 않는다")
  void supervisorDown() {
    when(supervisor.listBots()).thenReturn(Reply.of(Outcome.UNAVAILABLE));

    job().dispatch();

    verify(store, never()).claim(any(), any(), any());
    verifyNoInteractions(core);
  }

  @Test
  @DisplayName("빈 계정이 없으면(꺼진 봇이 쥔 계정 포함) 차지하지 않는다 — 다음 실행에 다시")
  void noFreeAccount() {
    listing(
        "{\"botId\":\"%s\",\"userUid\":\"%s\",\"run\":{\"status\":\"OFF\",\"endReason\":\"ADMIN\"}}"
            .formatted(BOT, A),
        "{\"botId\":\"%s\",\"userUid\":\"%s\",\"run\":{\"status\":\"RUNNING\"}}"
            .formatted(UUID.randomUUID(), B));

    job().dispatch();

    verify(store, never()).claim(any(), any(), any());
    verifyNoInteractions(core);
  }

  @Test
  @DisplayName("다른 태스크가 먼저 차지했으면 core·감독 추가를 부르지 않는다")
  void lostClaim() {
    listing();
    when(store.claim(SLOT, A, NOW)).thenReturn(false);

    job().dispatch();

    verifyNoInteractions(core);
    verify(supervisor, never()).createScheduledBot(any(), any(), any(), any());
  }

  @Test
  @DisplayName("띄우기 — 계정 A 차지 → core 첫 RT → 감독 편성 봇 추가(actor system:schedule) → 봇 적기 → 감사")
  void opens() {
    listing();
    when(store.claim(SLOT, A, NOW)).thenReturn(true);
    when(core.issue(A)).thenReturn(new SystemTokenOutcome.Issued("rt1"));
    when(supervisor.createScheduledBot(A, "rt1", SETTINGS, "system:schedule"))
        .thenReturn(
            Reply.ok(new Accepted("sup-1", JSON.readTree("{\"botId\":\"%s\"}".formatted(BOT)))));
    when(store.recordBot(SLOT, 1, BOT, "sup-1", NOW)).thenReturn(true);

    assertThat(job().dispatch()).isEqualTo(1);

    verify(store).recordBot(SLOT, 1, BOT, "sup-1", NOW);
    verify(audit).record(eq("cowatch_bot.create"), eq(SLOT), eq(BOT), eq(A), eq("sup-1"), any());
  }

  @Test
  @DisplayName("감독이 계정을 거절하면(이미 봇 있음) 고른 계정을 놓는다 — 남의 봇을 되찾지 않게")
  void accountInUseReleases() {
    listing();
    when(store.claim(SLOT, A, NOW)).thenReturn(true);
    when(core.issue(A)).thenReturn(new SystemTokenOutcome.Issued("rt1"));
    when(supervisor.createScheduledBot(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.ACCOUNT_IN_USE));

    job().dispatch();

    verify(store).releaseAccount(SLOT, 1);
    verify(store, never()).recordBot(any(), anyInt(), any(), any(), any());
  }

  @Test
  @DisplayName("core 첫 RT 를 못 받으면 감독을 부르지 않는다(차지는 남고 다음 실행이 다시 시도)")
  void coreUnavailable() {
    listing();
    when(store.claim(SLOT, A, NOW)).thenReturn(true);
    when(core.issue(A)).thenReturn(new SystemTokenOutcome.Unavailable("503"));

    job().dispatch();

    verify(supervisor, never()).createScheduledBot(any(), any(), any(), any());
  }
}
