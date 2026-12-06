package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 실행·중지(SPEC-FDH-307-admin-be §2 실행·중지 · ARCH-FDH-336 §5 ① 실행 순서).
 *
 * <p>계정 상태·첫 RT 갈래는 {@link CowatchBotAccountPickIT}가 본다(SPEC-FDH-336-admin-be 케이스 49~53).
 */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotRunStopIT extends CowatchBotIntegrationTest {

  private HttpReply run(UUID botId) {
    return admin("POST", "/v1/cowatch-bots/" + botId + "/run", "{}");
  }

  private HttpReply stop(UUID botId) {
    return admin("POST", "/v1/cowatch-bots/" + botId + "/stop", "{}");
  }

  private void startAccepts(String run) {
    when(supervisor.startBot(any(), any())).thenReturn(accepted(botX(run)));
  }

  @Test
  @DisplayName(
      "케이스 88·125·126 — 정상 실행: 200 OPENING · start 에 rt1 · 감사 run 1행 · 순서 GET → 계정 → core → start")
  void runs(CapturedOutput output) {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts(RUN_OPENING);

    HttpReply reply = run(X);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("run.status").asString()).isEqualTo("OPENING");
    assertThat(auditCount(CowatchBotAuditActions.RUN)).isEqualTo(1);
    InOrder order = inOrder(supervisor, memberReader, coreTokenClient);
    order.verify(supervisor).getBot(X);
    order.verify(memberReader).findState(A);
    order.verify(coreTokenClient).issue(A);
    order.verify(supervisor).startBot(X, RT1);
    assertNoSecrets(reply);
    assertThat(output.getAll()).doesNotContain(RT1).doesNotContain(SUPERVISOR_TOKEN);
  }

  @Test
  @DisplayName("케이스 90 — RUNNING·OPENING 봇 실행은 409 cowatch-bot-running · core 0회")
  void runningBot() {
    for (String state : new String[] {RUN_RUNNING, RUN_OPENING}) {
      detailing(X, botX(state));

      HttpReply reply = run(X);

      assertThat(reply.status()).isEqualTo(409);
      assertThat(reply.type()).isEqualTo("cowatch-bot-running");
    }
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName(
      "케이스 91·92 — 감독 GET 404 는 404, 연결 실패는 503 bot-server-unavailable · 둘 다 계정 읽기·core 0회")
  void unknownOrDownBeforeCore() {
    when(supervisor.getBot(X)).thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = run(X);
    assertThat(missing.status()).isEqualTo(404);
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");

    supervisorDown();
    HttpReply down = run(X);
    assertThat(down.status()).isEqualTo(503);
    assertThat(down.type()).isEqualTo("bot-server-unavailable");
    verify(memberReader, never()).findState(any());
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName("케이스 95 — start 시간 초과·502 는 503 bot-server-unavailable · 감사 0행")
  void startFails() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    when(supervisor.startBot(any(), any())).thenReturn(Reply.of(Outcome.UNAVAILABLE));

    HttpReply reply = run(X);

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 96 — start 409 bot-running·404 bot-not-found 는 409·404")
  void startRaces() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();

    when(supervisor.startBot(any(), any())).thenReturn(Reply.of(Outcome.RUNNING));
    HttpReply running = run(X);
    when(supervisor.startBot(any(), any())).thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = run(X);

    assertThat(running.type()).isEqualTo("cowatch-bot-running");
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");
  }

  @Test
  @DisplayName("케이스 97 — start 202 인데 bot.run OFF·CRASHED 면 200 · OFF·CRASHED · 감사 run 1행")
  void startAcceptedButCrashed() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts(runOff("CRASHED"));

    HttpReply reply = run(X);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.path("run.status").asString()).isEqualTo("OFF");
    assertThat(reply.path("run.endReason").asString()).isEqualTo("CRASHED");
    assertThat(auditCount(CowatchBotAuditActions.RUN)).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 98 — 감독 목록에 RUNNING 10개가 있어도 11번째 봇 실행은 200(상한 없음)")
  void noRunningLimit() {
    List<String> bots = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      bots.add(
          botJson(
              UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-0000000000%02d".formatted(i)),
              UUID.fromString("0199a4e7-7c3b-7d21-9f40-0000000000%02d".formatted(i)),
              SETTINGS_S,
              RUN_RUNNING));
    }
    listing(bots.toArray(String[]::new));
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts(RUN_OPENING);

    assertThat(run(X).status()).isEqualTo(200);
  }

  @Test
  @DisplayName("케이스 100 — 도는 X 중지: 200 OFF · 감사 stop 1행 · detail.settings = S")
  void stops() {
    when(supervisor.stopBot(X)).thenReturn(accepted(botX(runOff("ADMIN"))));

    HttpReply reply = stop(X);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("run.status").asString()).isEqualTo("OFF");
    assertThat(reply.path("run.endReason").asString()).isEqualTo("ADMIN");
    assertThat(auditCount(CowatchBotAuditActions.STOP)).isEqualTo(1);
    assertThat(lastAuditDetail().path("settings")).isEqualTo(json(SETTINGS_S));
  }

  @Test
  @DisplayName("케이스 101 — 꺼진 봇 중지도 감독 202 면 200 · 감사 1행")
  void stopsIdleBot() {
    when(supervisor.stopBot(X)).thenReturn(accepted(botX(runOff("CRASHED"))));

    assertThat(stop(X).status()).isEqualTo(200);
    assertThat(auditCount(CowatchBotAuditActions.STOP)).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 102 — 중지 404·연결 실패는 404·503 · 감사 0행")
  void stopFails() {
    when(supervisor.stopBot(X)).thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = stop(X);
    when(supervisor.stopBot(X)).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    HttpReply down = stop(X);

    assertThat(missing.status()).isEqualTo(404);
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");
    assertThat(down.status()).isEqualTo(503);
    assertThat(down.type()).isEqualTo("bot-server-unavailable");
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 31(실행·중지) — 감독 202 뒤 이름 읽기가 터지면 둘 다 200 · 이름 null · 감사 1행씩")
  void namesFailAfterRunAndStop() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts(RUN_OPENING);
    when(supervisor.stopBot(X)).thenReturn(accepted(botX(runOff("ADMIN"))));
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(memberReader)
        .findProfiles(any());
    doThrow(new DataAccessResourceFailureException("cowatch DB 순단"))
        .when(catalogReader)
        .loadAll(any());

    for (HttpReply reply : new HttpReply[] {run(X), stop(X)}) {
      assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
      assertThat(reply.path("account.nickname").isNull()).isTrue();
      assertThat(reply.path("title.titleKo").isNull()).isTrue();
      assertThat(reply.path("range.start.seasonNumber").isNull()).isTrue();
      assertThat(reply.path("range.start.cowatchEpisodeId").asLong()).isEqualTo(T_S1E1);
    }
    assertThat(auditCount(CowatchBotAuditActions.RUN)).isEqualTo(1);
    assertThat(auditCount(CowatchBotAuditActions.STOP)).isEqualTo(1);
    verify(supervisor).startBot(eq(X), eq(RT1));
  }
}
