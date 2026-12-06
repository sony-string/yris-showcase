package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.service.ApplyMode;
import com.yris.admin.cowatchbot.service.BotSettings;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.testsupport.CowatchTvingLinks;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

/** 설정 바꾸기·지우기(SPEC-FDH-307-admin-be §2 설정 바꾸기·지우기 · §3.8). */
class CowatchBotSettingsDeleteIT extends CowatchBotIntegrationTest {

  /** 끝을 S2E12 로 줄인 설정. */
  private static final String TO_S2E12 = settings(T, T_S1E1, T_S2E12, "진격의 거인 정주행", WAIT_NOTICE);

  /**
   * 본문에 {@code settings.provider}가 없으면 바꾸기가 감독 {@code GET /bots/{botId}}로 지금 OTT를
   * 읽는다(SPEC-FDH-409-admin §3.6) — 기본은 provider 없는 옛 저장값의 X(넷플릭스)다. TVING 케이스는 다시 심는다.
   */
  @BeforeEach
  void currentBotIsNetflix() {
    detailing(X, botX(RUN_RUNNING));
  }

  private HttpReply change(String settings, String applyMode) {
    return admin(
        "PUT",
        "/v1/cowatch-bots/" + X + "/settings",
        "{\"settings\":%s,\"applyMode\":%s}".formatted(settings, applyMode));
  }

  /** 감독 PUT 202 — 받은 설정으로 바꾼 X, 실행 칸은 {@code run}, 버전은 {@code version}. */
  private void updateAccepts(String run, long version) {
    when(supervisor.updateSettings(any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              BotSettings settings = invocation.getArgument(1);
              return accepted(
                  botJson(X, A, objectMapper.writeValueAsString(settings), version, run));
            });
  }

  private ApplyMode sentMode() {
    ArgumentCaptor<ApplyMode> captor = ArgumentCaptor.forClass(ApplyMode.class);
    verify(supervisor).updateSettings(eq(X), any(), captor.capture(), eq(KYP));
    return captor.getValue();
  }

  @Test
  @DisplayName(
      "케이스 103 — 도는 X 끝을 S2E12 로, NEXT_ROUND: 감독 PUT 본문 그대로 · 200 · 감사 update NEXT_ROUND·configVersion")
  void nextRound() {
    updateAccepts(RUN_RUNNING, 2);

    HttpReply reply = change(TO_S2E12, "\"NEXT_ROUND\"");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    ArgumentCaptor<BotSettings> settings = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor).updateSettings(eq(X), settings.capture(), eq(ApplyMode.NEXT_ROUND), eq(KYP));
    assertThat(settings.getValue().endCowatchEpisodeId()).isEqualTo(T_S2E12);
    assertThat(auditCount(CowatchBotAuditActions.UPDATE)).isEqualTo(1);
    JsonNode detail = lastAuditDetail();
    assertThat(detail.path("applyMode").asString()).isEqualTo("NEXT_ROUND");
    assertThat(detail.path("configVersion").asLong()).isEqualTo(2);
    assertThat(detail.path("settings").path("endCowatchEpisodeId").asLong()).isEqualTo(T_S2E12);
    assertThat(reply.path("configVersion").asLong()).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 104 — RESTART_NOW 는 감독·감사 모두 RESTART_NOW")
  void restartNow() {
    updateAccepts(RUN_RUNNING, 2);

    assertThat(change(TO_S2E12, "\"RESTART_NOW\"").status()).isEqualTo(200);

    assertThat(sentMode()).isEqualTo(ApplyMode.RESTART_NOW);
    assertThat(lastAuditDetail().path("applyMode").asString()).isEqualTo("RESTART_NOW");
  }

  @Test
  @DisplayName("케이스 105 — 도는 봇에 applyMode null 은 감독에 null, 감사 NEXT_ROUND")
  void nullOnRunningBot() {
    updateAccepts(RUN_RUNNING, 2);

    assertThat(change(TO_S2E12, "null").status()).isEqualTo(200);

    assertThat(sentMode()).isNull();
    assertThat(lastAuditDetail().path("applyMode").asString()).isEqualTo("NEXT_ROUND");
  }

  @Test
  @DisplayName("케이스 106 — 꺼진 봇에 NEXT_ROUND 는 200 · 감독에 그대로 · 감사 applyMode null")
  void idleBot() {
    updateAccepts(runOff("ADMIN"), 2);

    assertThat(change(TO_S2E12, "\"NEXT_ROUND\"").status()).isEqualTo(200);

    assertThat(sentMode()).isEqualTo(ApplyMode.NEXT_ROUND);
    JsonNode detail = lastAuditDetail();
    assertThat(detail.has("applyMode")).isTrue();
    assertThat(detail.path("applyMode").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 107(통합) — applyMode \"LATER\"·1, settings 없음은 400 · 감독 0회")
  void badFormat() {
    for (String body :
        new String[] {
          "{\"settings\":%s,\"applyMode\":\"LATER\"}".formatted(SETTINGS_S),
          "{\"settings\":%s,\"applyMode\":1}".formatted(SETTINGS_S),
          "{\"applyMode\":\"NEXT_ROUND\"}"
        }) {
      HttpReply reply = admin("PUT", "/v1/cowatch-bots/" + X + "/settings", body);
      assertThat(reply.status()).as(body).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
    }
    verifyNoInteractions(supervisor);
  }

  @Test
  @DisplayName("케이스 108 — 금칙어 제목·앞당김 181 은 422 · 감독 0회")
  void settingsRejected() throws IOException {
    String forbidden;
    try (InputStream in =
        new ClassPathResource("cowatchbot/moderation/forbidden-words.txt").getInputStream()) {
      forbidden =
          new String(in.readAllBytes(), StandardCharsets.UTF_8)
              .lines()
              .map(String::strip)
              .filter(line -> !line.isEmpty() && !line.startsWith("#"))
              .findFirst()
              .orElseThrow();
    }
    HttpReply title = change(settings(T, T_S1E1, T_S4E35, "정주행 " + forbidden, WAIT_NOTICE), "null");
    HttpReply trim = change(SETTINGS_S.replace("\"endTrimSec\":0", "\"endTrimSec\":181"), "null");

    assertThat(title.path("reason").asString()).isEqualTo("ROOM_TITLE_REJECTED");
    assertThat(trim.path("reason").asString()).isEqualTo("END_TRIM_RANGE");
    assertThat(trim.path("field").asString()).isEqualTo("endTrimSec");
    verifyNoInteractions(supervisor);
  }

  @Test
  @DisplayName("케이스 109 — 감독 404·연결 실패는 404·503 · 감사 0행")
  void supervisorFails() {
    when(supervisor.updateSettings(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = change(SETTINGS_S, "null");
    when(supervisor.updateSettings(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.UNAVAILABLE));
    HttpReply down = change(SETTINGS_S, "null");

    assertThat(missing.status()).isEqualTo(404);
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");
    assertThat(down.status()).isEqualTo(503);
    assertThat(down.type()).isEqualTo("bot-server-unavailable");
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 110 — 같은 값 바꾸기도 감독 202(버전 그대로)면 200 · 감사 1행")
  void sameSettings() {
    updateAccepts(RUN_RUNNING, 1);

    HttpReply reply = change(SETTINGS_S, "null");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.path("configVersion").asLong()).isEqualTo(1);
    assertThat(auditCount(CowatchBotAuditActions.UPDATE)).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 32(설정 바꾸기) — waitNotice 가 없거나 null 이면 감독이 받은 값은 §3.3 기본값")
  void defaultsWaitNotice() {
    updateAccepts(RUN_RUNNING, 2);
    String base = settings(T, T_S1E1, T_S4E35, "진격의 거인 정주행", "null");
    String missing = base.replace(",\"waitNotice\":null", "");

    for (String settings : new String[] {missing, base}) {
      assertThat(change(settings, "null").status()).isEqualTo(200);
    }

    ArgumentCaptor<BotSettings> captor = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor, times(2)).updateSettings(any(), captor.capture(), any(), any());
    assertThat(captor.getAllValues())
        .allSatisfy(
            sent -> assertThat(sent.waitNotice()).isEqualTo(BotSettings.WaitNotice.DEFAULT));
  }

  @Test
  @DisplayName("케이스 111 — 꺼진 X 지우기: 200 {} · 감사 delete 1행 · detail.settings = 지운 봇 설정")
  void deletes() {
    when(supervisor.deleteBot(X)).thenReturn(accepted(botX(runOff("ADMIN"))));

    HttpReply reply = admin("DELETE", "/v1/cowatch-bots/" + X, null);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.raw()).isEqualTo("{}");
    assertThat(auditCount(CowatchBotAuditActions.DELETE)).isEqualTo(1);
    assertThat(lastAuditDetail().path("settings")).isEqualTo(json(SETTINGS_S));
    assertThat(lastAudit().get("target_label")).isEqualTo(A.toString());
  }

  @Test
  @DisplayName("케이스 112 — 도는 봇 지우기는 409 cowatch-bot-running · 감사 0행")
  void deleteRunning() {
    when(supervisor.deleteBot(X)).thenReturn(Reply.of(Outcome.RUNNING));

    HttpReply reply = admin("DELETE", "/v1/cowatch-bots/" + X, null);

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("cowatch-bot-running");
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 113 — 지우기 404·연결 실패는 404·503")
  void deleteFails() {
    when(supervisor.deleteBot(X)).thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = admin("DELETE", "/v1/cowatch-bots/" + X, null);
    when(supervisor.deleteBot(X)).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    HttpReply down = admin("DELETE", "/v1/cowatch-bots/" + X, null);

    assertThat(missing.status()).isEqualTo(404);
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");
    assertThat(down.status()).isEqualTo(503);
    assertThat(down.type()).isEqualTo("bot-server-unavailable");
  }

  @Test
  @DisplayName(
      "A53 — TVING 봇에 settings.provider 없는 PUT: 감독 GET 1회, 감독 본문 settings.provider TVING / 시작 회차에 TVING 링크 없으면 422")
  void keepsCurrentProvider() {
    for (long episode = T_S1E1; episode <= T_S1E1 + 3; episode++) {
      CowatchTvingLinks.insert(cowatchDb, T, episode, "E0033000%02d".formatted(episode - 48), 1440);
    }
    String tvingSettings = SETTINGS_S.strip().replaceFirst("}$", ",\"provider\":\"TVING\"}");
    detailing(X, botJson(X, A, tvingSettings, RUN_RUNNING));
    updateAccepts(RUN_RUNNING, 2);

    HttpReply reply = change(SETTINGS_S, "null");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    verify(supervisor, times(1)).getBot(X);
    ArgumentCaptor<BotSettings> sent = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor).updateSettings(eq(X), sent.capture(), any(), eq(KYP));
    assertThat(sent.getValue().provider()).isEqualTo(Provider.TVING);

    HttpReply unlinked = change(settings(T, T_S1E8, T_S4E35, "진격의 거인 정주행", WAIT_NOTICE), "null");
    assertThat(unlinked.status()).as(unlinked.raw()).isEqualTo(422);
    assertThat(unlinked.path("reason").asString()).isEqualTo("START_EPISODE_UNLINKED");
  }
}
