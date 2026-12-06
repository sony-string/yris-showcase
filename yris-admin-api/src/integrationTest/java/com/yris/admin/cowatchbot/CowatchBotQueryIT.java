package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.yris.admin.common.config.CowatchBotProperties;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.HttpBotSupervisorClient;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 조회 셋 — 목록·상세·기록(SPEC-FDH-307-admin-be §2 목록·상세·기록 · §3.6·§3.7). */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotQueryIT extends CowatchBotIntegrationTest {

  private static final String F_SETTINGS = settings(F, F_S1E1, F_S1E3, "프리렌 정주행", WAIT_NOTICE);
  private static final String H_SETTINGS = settings(H, H_S1E1, H_S1E1, "하이큐 정주행", WAIT_NOTICE);

  private HttpReply list() {
    return admin("GET", "/v1/cowatch-bots", null);
  }

  private HttpReply detail(String botId) {
    return admin("GET", "/v1/cowatch-bots/" + botId, null);
  }

  private HttpReply events(UUID botId) {
    return admin("GET", "/v1/cowatch-bots/" + botId + "/events", null);
  }

  private static String record(long seq, String type, String detail) {
    return "{\"seq\":%d,\"type\":\"%s\",\"occurredAt\":\"2026-10-21T07:%02d:00.000Z\",\"detail\":%s}"
        .formatted(seq, type, seq % 60, detail);
  }

  @Test
  @DisplayName("케이스 62 — 감독 순서 그대로 · runningCount 2 · botServer 감독 값")
  void listsInSupervisorOrder() {
    listing(
        botJson(Y, B, F_SETTINGS, runOff("LOGIN_REJECTED")),
        botX(RUN_RUNNING),
        botJson(Z, C, H_SETTINGS, RUN_OPENING));

    HttpReply reply = list();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    JsonNode items = reply.json().path("items");
    assertThat(items).hasSize(3);
    assertThat(items.get(0).path("botId").asString()).isEqualTo(Y.toString());
    assertThat(items.get(1).path("botId").asString()).isEqualTo(X.toString());
    assertThat(items.get(2).path("botId").asString()).isEqualTo(Z.toString());
    assertThat(items.get(0).path("account").path("nickname").asString()).isEqualTo("프리렌봇");
    assertThat(items.get(2).path("title").path("titleKo").asString()).isEqualTo("하이큐!!");
    assertThat(reply.path("runningCount").asInt()).isEqualTo(2);
    assertThat(reply.path("botServer.reachable").asBoolean()).isTrue();
    assertThat(reply.path("botServer.instanceId").asString()).isEqualTo(INSTANCE);
    assertThat(reply.path("botServer.startedAt").asString()).isEqualTo(STARTED);
  }

  @Test
  @DisplayName("케이스 63 — 감독 bots [] 면 200 · items [] · runningCount 0 · startedAt 감독 값")
  void emptyList() {
    listing();

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items")).isEmpty();
    assertThat(reply.path("runningCount").asInt()).isZero();
    assertThat(reply.path("botServer.startedAt").asString()).isEqualTo(STARTED);
  }

  @Test
  @DisplayName("케이스 64 — 감독 연결 실패면 200 · reachable false · 칸 셋 null · items [] · DB 읽기 0회")
  void supervisorDownList() {
    supervisorDown();

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.path("botServer.reachable").asBoolean()).isFalse();
    assertThat(reply.path("botServer.instanceId").isNull()).isTrue();
    assertThat(reply.path("botServer.startedAt").isNull()).isTrue();
    assertThat(reply.path("runningCount").isNull()).isTrue();
    assertThat(reply.json().path("items")).isEmpty();
    verifyNoInteractions(memberReader, catalogReader);
  }

  @Test
  @DisplayName("케이스 65 — 감독 401·502·깨진 JSON·instanceId 없음은 넷 다 64와 같고, 502만 WARN 나머지는 ERROR")
  void supervisorAnswersOddly(CapturedOutput output) {
    String base = "http://supervisor.test";
    Object[][] rows = {
      {HttpStatus.UNAUTHORIZED, "{\"type\":\"unauthenticated\"}", "ERROR"},
      {HttpStatus.BAD_GATEWAY, "", "WARN"},
      {HttpStatus.OK, "{\"instanceId\":", "ERROR"},
      {HttpStatus.OK, "{\"startedAt\":\"" + STARTED + "\",\"bots\":[]}", "ERROR"}
    };
    for (Object[] row : rows) {
      RestClient.Builder builder = RestClient.builder().baseUrl(base);
      MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
      HttpBotSupervisorClient real =
          new HttpBotSupervisorClient(
              builder.build(),
              new CowatchBotProperties(new CowatchBotProperties.Supervisor(base, "t")));
      server
          .expect(requestTo(base + "/bots"))
          .andRespond(
              withStatus((HttpStatus) row[0])
                  .contentType(MediaType.APPLICATION_JSON)
                  .body((String) row[1]));
      doAnswer(invocation -> real.listBots()).when(supervisor).listBots();
      int before = output.getAll().length();

      HttpReply reply = list();

      assertThat(reply.status()).as("%s", row[0]).isEqualTo(200);
      assertThat(reply.path("botServer.reachable").asBoolean()).isFalse();
      assertThat(reply.path("runningCount").isNull()).isTrue();
      assertThat(reply.json().path("items")).isEmpty();
      assertThat(output.getAll().substring(before)).as("%s", row[0]).contains((String) row[2]);
      server.verify();
    }
  }

  @Test
  @DisplayName("케이스 66 — 목록 연속 2회면 감독 GET /bots 2회(담아 두지 않음)")
  void noCaching() {
    listing();

    list();
    list();

    verify(supervisor, times(2)).listBots();
  }

  @Test
  @DisplayName(
      "케이스 67 — 모양 다른 봇 X(endReason NETWORK_LOST / settings.endTrimSec 없음)는 빠지고 ERROR 에 botId·칸 이름만")
  void dropsOddBot(CapturedOutput output) {
    String lostX =
        botX(
            "{\"status\":\"OFF\",\"endReason\":\"NETWORK_LOST\",\"endedAt\":\"2026-10-21T07:00:00Z\"}");
    String noTrimX = botX(RUN_RUNNING).replace("\"endTrimSec\":0,", "");
    for (String[] oddCase :
        new String[][] {{lostX, "run.endReason"}, {noTrimX, "settings.endTrimSec"}}) {
      listing(
          botJson(Y, B, F_SETTINGS, RUN_RUNNING),
          oddCase[0],
          botJson(Z, C, H_SETTINGS, RUN_OPENING));
      int before = output.getAll().length();

      HttpReply reply = list();

      assertThat(reply.json().path("items")).hasSize(2);
      assertThat(reply.path("runningCount").asInt()).isEqualTo(2);
      String log = output.getAll().substring(before);
      assertThat(log).contains("ERROR").contains("botId=" + X).contains("field=" + oddCase[1]);
      assertThat(log).doesNotContain("진격의 거인 정주행");
    }
  }

  @Test
  @DisplayName("케이스 68 — 운영 중 진행 칸 그대로 · 회차 둘의 titleKo 는 작품 DB 이름 · room 칸")
  void progress() {
    listing(botX(RUN_RUNNING));

    JsonNode progress = list().json().path("items").get(0).path("run").path("progress");

    assertThat(progress.path("roomId").asString()).isEqualTo("r_01a1");
    assertThat(progress.path("roomTitle").asString()).isEqualTo("진격의 거인 정주행");
    assertThat(progress.path("roomOpenedAt").asString()).isEqualTo("2026-10-21T07:30:05.000Z");
    assertThat(progress.path("episode").path("cowatchEpisodeId").asLong()).isEqualTo(T_S1E7);
    assertThat(progress.path("episode").path("titleKo").asString()).isEqualTo("1기 7화");
    assertThat(progress.path("nextEpisode").path("titleKo").asString()).isEqualTo("1기 8화");
    assertThat(progress.path("positionMs").asLong()).isEqualTo(750_000);
    assertThat(progress.path("episodeLengthMs").asLong()).isEqualTo(1_560_000);
    assertThat(progress.path("viewerCount").asInt()).isEqualTo(3);
    assertThat(progress.path("roundIndex").asInt()).isEqualTo(7);
    assertThat(progress.path("roundTotal").asInt()).isEqualTo(94);
    assertThat(progress.path("connection").asString()).isEqualTo("CONNECTED");
  }

  @Test
  @DisplayName("케이스 70 — 지운 작품 T: titleKo null · range 번호·이름 null · id 그대로 · playableCount 0")
  void deletedTitle() {
    deleteTitle(T);
    listing(botX(runOff("ADMIN")));

    JsonNode item = list().json().path("items").get(0);

    assertThat(item.path("title").path("titleKo").isNull()).isTrue();
    for (String end : new String[] {"start", "end"}) {
      JsonNode episode = item.path("range").path(end);
      assertThat(episode.path("seasonNumber").isNull()).isTrue();
      assertThat(episode.path("episodeNumber").isNull()).isTrue();
      assertThat(episode.path("titleKo").isNull()).isTrue();
    }
    assertThat(item.path("range").path("start").path("cowatchEpisodeId").asLong())
        .isEqualTo(T_S1E1);
    assertThat(item.path("playableCount").asInt()).isZero();
  }

  @Test
  @DisplayName("케이스 71 — 탈퇴한 계정 A: account.uid A · nickname·nicknameCode null")
  void withdrawnAccount() {
    withdraw(A);
    listing(botX(runOff("ADMIN")));

    JsonNode account = list().json().path("items").get(0).path("account");

    assertThat(account.path("uid").asString()).isEqualTo(A.toString());
    assertThat(account.path("nickname").isNull()).isTrue();
    assertThat(account.path("nicknameCode").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 72 — 봇 10개(계정 10·작품 T 6·F 4)는 findProfiles 1회 · 작품 읽기 2회")
  void batchesNames() {
    List<String> bots = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      UUID account = UUID.fromString("0199a4e7-7c3b-7d21-9f40-0000000001%02d".formatted(i));
      insertMember(account, "봇" + i, 1000 + i);
      bots.add(
          botJson(
              UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-0000000001%02d".formatted(i)),
              account,
              i < 6 ? SETTINGS_S : F_SETTINGS,
              RUN_OPENING));
    }
    listing(bots.toArray(String[]::new));

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items")).hasSize(10);
    verify(memberReader, times(1)).findProfiles(any());
    verify(titleRepository, times(2)).findLive(anyLong());
  }

  @Test
  @DisplayName("케이스 73 — 목록·상세에서 findProfiles 가 터지면 둘 다 503 upstream-unavailable")
  void namesFailOnQuery() {
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(memberReader)
        .findProfiles(any());
    listing(botX(RUN_RUNNING));
    detailing(X, botX(RUN_RUNNING));

    HttpReply listed = list();
    HttpReply detailed = detail(X.toString());

    assertThat(listed.status()).isEqualTo(503);
    assertThat(listed.type()).isEqualTo("upstream-unavailable");
    assertThat(detailed.status()).isEqualTo(503);
    assertThat(detailed.type()).isEqualTo("upstream-unavailable");
  }

  @Test
  @DisplayName("케이스 76 — 상세: 봇요약 칸 + botServer·settings·configVersion·created/updated = 감독 Bot")
  void detailFields() {
    detailing(X, botJson(X, A, SETTINGS_S, 3, RUN_RUNNING));

    HttpReply reply = detail(X.toString());

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("botId").asString()).isEqualTo(X.toString());
    assertThat(reply.path("account.nickname").asString()).isEqualTo("진격봇");
    assertThat(reply.path("roomTitle").asString()).isEqualTo("진격의 거인 정주행");
    assertThat(reply.path("run.status").asString()).isEqualTo("RUNNING");
    assertThat(reply.path("botServer.startedAt").asString()).isEqualTo(STARTED);
    // 감독 옛 저장값에 provider가 없으면 응답은 NETFLIX다(SPEC-FDH-409-admin A50).
    assertThat(reply.json().path("settings"))
        .isEqualTo(((ObjectNode) json(SETTINGS_S)).put("provider", "NETFLIX"));
    assertThat(reply.path("configVersion").asLong()).isEqualTo(3);
    assertThat(reply.path("createdAt").asString()).isEqualTo("2026-10-21T06:00:00.000Z");
    assertThat(reply.path("createdBy").asString()).isEqualTo("admin-example2");
    assertThat(reply.path("updatedAt").asString()).isEqualTo("2026-10-21T06:30:00.000Z");
    assertThat(reply.path("updatedBy").asString()).isEqualTo("admin-example3");
  }

  @Test
  @DisplayName("케이스 77 — 감독 404 bot-not-found 는 404 cowatch-bot-not-found")
  void unknownBot() {
    when(supervisor.getBot(X)).thenReturn(Reply.of(Outcome.NOT_FOUND));

    HttpReply reply = detail(X.toString());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("cowatch-bot-not-found");
  }

  @Test
  @DisplayName("케이스 78 — /abc·/5f0c2b1e 는 400 invalid-request · 감독 0회")
  void badPath() {
    for (String botId : new String[] {"abc", "5f0c2b1e"}) {
      HttpReply reply = detail(botId);
      assertThat(reply.status()).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
    }
    verifyNoInteractions(supervisor);
  }

  @Test
  @DisplayName("케이스 79(통합) — 대문자 botId 도 받고 감독에는 소문자로 보낸다")
  void uppercaseBotId() {
    detailing(X, botX(RUN_RUNNING));

    assertThat(detail(X.toString().toUpperCase()).status()).isEqualTo(200);
    verify(supervisor).getBot(X);
  }

  @Test
  @DisplayName("케이스 80 — 상세에서 감독 연결 실패면 200 · 본문 키는 botServer 하나 · reachable false")
  void supervisorDownDetail() {
    supervisorDown();

    HttpReply reply = detail(X.toString());

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().propertyNames()).containsExactly("botServer");
    assertThat(reply.path("botServer.reachable").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("케이스 81 — 상세 봇 run.status PAUSED 는 503 bot-server-unavailable · ERROR")
  void oddDetail(CapturedOutput output) {
    detailing(X, botX("{\"status\":\"PAUSED\"}"));

    HttpReply reply = detail(X.toString());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    assertThat(output.getAll()).contains("ERROR").contains("field=run.status");
  }

  @Test
  @DisplayName("케이스 82 — 꺼진 X(OFF·ADMIN·endedAt): run OFF · endReason ADMIN · progress null")
  void idleDetail() {
    detailing(X, botX(runOff("ADMIN")));

    HttpReply reply = detail(X.toString());

    assertThat(reply.path("run.status").asString()).isEqualTo("OFF");
    assertThat(reply.path("run.endReason").asString()).isEqualTo("ADMIN");
    assertThat(reply.path("run.endedAt").asString()).isEqualTo("2026-10-21T07:40:00.000Z");
    assertThat(reply.path("run.progress").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 83 — 기록 3건 그대로(순서·detail), 회차 이름 없음, botServer 감독 값")
  void eventsVerbatim() {
    String next =
        record(
            37,
            "NEXT_EPISODE",
            "{\"from\":{\"cowatchEpisodeId\":55},\"to\":{\"cowatchEpisodeId\":56}}");
    String notice =
        record(36, "WAIT_NOTICE_SENT", "{\"final\":false,\"episode\":{\"cowatchEpisodeId\":55}}");
    String opened =
        record(
            35,
            "ROOM_OPENED",
            "{\"roomId\":\"r_01a1\",\"roomTitle\":\"진격\",\"episode\":{\"cowatchEpisodeId\":49}}");
    detailing(X, botX(RUN_RUNNING), next, notice, opened);

    HttpReply reply = events(X);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    JsonNode items = reply.json().path("items");
    assertThat(items).hasSize(3);
    assertThat(items.get(0)).isEqualTo(json(next));
    assertThat(items.get(1)).isEqualTo(json(notice));
    assertThat(items.get(2)).isEqualTo(json(opened));
    assertThat(reply.raw()).doesNotContain("1기 7화");
    assertThat(reply.path("botServer.instanceId").asString()).isEqualTo(INSTANCE);
    assertThat(reply.path("botServer.startedAt").asString()).isEqualTo(STARTED);
  }

  @Test
  @DisplayName("케이스 84 — 감독 records 200건이면 items 200건")
  void twoHundredEvents() {
    String[] records = new String[200];
    for (int i = 0; i < 200; i++) {
      records[i] = record(200 - i, "LOGIN_REFRESHED", "{}");
    }
    detailing(X, botX(RUN_RUNNING), records);

    assertThat(events(X).json().path("items")).hasSize(200);
  }

  @Test
  @DisplayName("케이스 85 — 기록: 감독 404 는 404, 연결 실패는 200 items [] · reachable false")
  void eventsFailures() {
    when(supervisor.getBot(X)).thenReturn(Reply.of(Outcome.NOT_FOUND));
    HttpReply missing = events(X);
    supervisorDown();
    HttpReply down = events(X);

    assertThat(missing.status()).isEqualTo(404);
    assertThat(missing.type()).isEqualTo("cowatch-bot-not-found");
    assertThat(down.status()).isEqualTo(200);
    assertThat(down.json().path("items")).isEmpty();
    assertThat(down.path("botServer.reachable").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("케이스 86 — 기록 3건 중 type X 1건은 빠지고 ERROR")
  void dropsOddEventType(CapturedOutput output) {
    detailing(
        X,
        botX(RUN_RUNNING),
        record(3, "LOGIN_REFRESHED", "{}"),
        record(2, "X", "{}"),
        record(1, "LOGIN_REFRESHED", "{}"));

    assertThat(events(X).json().path("items")).hasSize(2);
    assertThat(output.getAll()).contains("ERROR").contains("field=type");
  }

  @Test
  @DisplayName("케이스 132 — 기록 3건 중 detail null 1건은 빠지고 ERROR 에 botId·칸 이름 detail 만")
  void dropsNullDetail(CapturedOutput output) {
    detailing(
        X,
        botX(RUN_RUNNING),
        record(3, "LOGIN_REFRESHED", "{}"),
        record(2, "RECONNECTED", "null"),
        record(1, "LOGIN_REFRESHED", "{}"));

    HttpReply reply = events(X);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items")).hasSize(2);
    assertThat(output.getAll()).contains("ERROR").contains("botId=" + X).contains("field=detail");
  }

  @Test
  @DisplayName("케이스 13(조회 부분) — 목록·상세는 admin_audit_log 를 남기지 않는다(users.view 포함)")
  void queriesLeaveNoAudit() {
    listing(botX(RUN_RUNNING));
    detailing(X, botX(RUN_RUNNING));

    assertThat(list().status()).isEqualTo(200);
    assertThat(detail(X.toString()).status()).isEqualTo(200);
    assertThat(events(X).status()).isEqualTo(200);

    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName(
      "케이스 131 — yris_admin 에 봇 설정·상태 표가 없다: 표는 admin_account·admin_audit_log·policy_draft 와 편성 실행 차지"
          + "(cowatch_schedule_dispatch — 편성마다 봇 번호만 적는다) 뿐, 최신 마이그레이션 V5")
  void schemaHasNoBotTables() {
    List<String> tables =
        adminDb
            .sql(
                """
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                   AND table_name <> 'flyway_schema_history'
                 ORDER BY table_name
                """)
            .query(String.class)
            .list();
    String latest =
        adminDb
            .sql(
                """
                SELECT version FROM flyway_schema_history
                 WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1
                """)
            .query(String.class)
            .single();

    assertThat(tables)
        .containsExactly(
            "admin_account", "admin_audit_log", "cowatch_schedule_dispatch", "policy_draft");
    assertThat(latest).isEqualTo("5");
  }
}
