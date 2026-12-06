package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.service.BotAccountAuditActions;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/**
 * 봇 시스템 계정 목록·지우기(SPEC-FDH-336-admin-be §2 계정 목록·계정 지우기·§3.4) — 케이스 21~40.
 *
 * <p>공통 준비 A·B·C(시스템)에 D(지운 시스템)·M(회원)을 더한다. 봇 X = 계정 A·작품 T, Y = 계정 B·작품 F·{@code OFF}.
 */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotAccountListDeleteIT extends CowatchBotIntegrationTest {

  private static final String F_SETTINGS = settings(F, F_S1E1, F_S1E3, "프리렌 정주행", WAIT_NOTICE);

  @Override
  Instant startInstant() {
    return ACCOUNT_CLOCK;
  }

  @BeforeEach
  void prepareAccounts() {
    insertDeletedAccountD();
    insertMemberM();
  }

  /** 봇 Y(계정 B·작품 F·OFF). */
  private static String botY() {
    return botJson(Y, B, F_SETTINGS, runOff("ADMIN"));
  }

  private HttpReply list() {
    return admin("GET", "/v1/cowatch-bot-accounts", null);
  }

  private HttpReply delete(String uid) {
    return admin("DELETE", "/v1/cowatch-bot-accounts/" + uid, null);
  }

  private HttpReply delete(UUID uid) {
    return delete(uid.toString());
  }

  private static List<String> uids(HttpReply reply) {
    List<String> uids = new ArrayList<>();
    reply.json().path("items").forEach(item -> uids.add(item.path("uid").asString()));
    return uids;
  }

  private static JsonNode item(HttpReply reply, UUID uid) {
    for (JsonNode item : reply.json().path("items")) {
      if (item.path("uid").asString().equals(uid.toString())) {
        return item;
      }
    }
    throw new AssertionError("목록에 " + uid + " 가 없다: " + reply.raw());
  }

  private Map<String, Object> userRow(UUID uid) {
    return coreDb
        .sql("SELECT deleted_at, updated_at FROM users WHERE uid = :uid")
        .param("uid", uid)
        .query()
        .singleRow();
  }

  private List<Map<String, Object>> coreSnapshot() {
    return coreDb
        .sql("SELECT uid, deleted_at, updated_at FROM users ORDER BY id")
        .query()
        .listOfRows();
  }

  // ─────────────────────────── 목록 ───────────────────────────

  @Test
  @DisplayName(
      "케이스 21 — A·B·C·D·M, 감독 [X(A RUNNING), Y(B OFF)]: C·B·A 순 · D·M 없음 · 봇 칸 · C null · 키 순서")
  void lists() {
    listing(botX(RUN_RUNNING), botY());

    HttpReply reply = list();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(uids(reply)).containsExactly(C.toString(), B.toString(), A.toString());
    // 와이어 키 순서는 admin-fe 가 계약으로 쓴다(SPEC-FDH-336-admin-be §3.1).
    assertThat(reply.json().propertyNames()).containsExactly("botServer", "items");
    assertThat(reply.path("botServer").propertyNames())
        .containsExactly("reachable", "instanceId", "startedAt");
    assertThat(reply.path("botServer.reachable").asBoolean()).isTrue();
    assertThat(reply.path("botServer.instanceId").asString()).isEqualTo(INSTANCE);
    assertThat(reply.path("botServer.startedAt").asString()).isEqualTo(STARTED);
    JsonNode a = item(reply, A);
    assertThat(a.propertyNames())
        .containsExactly("uid", "nickname", "nicknameCode", "createdAt", "bot");
    assertThat(a.path("bot").propertyNames()).containsExactly("botId", "status", "titleKo");
    assertThat(a.path("nickname").asString()).isEqualTo("진격봇");
    assertThat(a.path("nicknameCode").asString()).isEqualTo("004213");
    assertThat(a.path("bot").path("botId").asString()).isEqualTo(X.toString());
    assertThat(a.path("bot").path("status").asString()).isEqualTo("RUNNING");
    assertThat(a.path("bot").path("titleKo").asString()).isEqualTo("진격의 거인");
    JsonNode b = item(reply, B);
    assertThat(b.path("bot").propertyNames()).containsExactly("botId", "status", "titleKo");
    assertThat(b.path("nicknameCode").asString()).isEqualTo("000120");
    assertThat(b.path("bot").path("botId").asString()).isEqualTo(Y.toString());
    assertThat(b.path("bot").path("status").asString()).isEqualTo("OFF");
    assertThat(b.path("bot").path("titleKo").asString()).isEqualTo("장송의 프리렌");
    JsonNode c = item(reply, C);
    assertThat(c.has("bot")).isTrue();
    assertThat(c.path("bot").isNull()).isTrue();
    assertThat(c.propertyNames())
        .containsExactly("uid", "nickname", "nicknameCode", "createdAt", "bot");
  }

  @Test
  @DisplayName("케이스 22 — A·B 만든 시각이 같으면 id 큰 쪽(B)이 먼저")
  void sameCreatedAtByIdDesc() {
    coreDb
        .sql(
            "UPDATE users SET created_at = (SELECT created_at FROM users WHERE uid = :a) WHERE uid = :b")
        .param("a", A)
        .param("b", B)
        .update();
    listing();

    assertThat(uids(list())).containsExactly(C.toString(), B.toString(), A.toString());
    assertThat(userIdOf(B)).isGreaterThan(userIdOf(A));
  }

  @Test
  @DisplayName("케이스 23 — 시스템 계정이 없으면 200 · items [] · 감독 1회")
  void emptyList() {
    coreDb
        .sql(
            "DELETE FROM user_profiles WHERE user_id IN (SELECT id FROM users WHERE kind = 'SYSTEM')")
        .update();
    coreDb.sql("DELETE FROM users WHERE kind = 'SYSTEM'").update();
    listing(botX(RUN_RUNNING));

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items").isArray()).isTrue();
    assertThat(reply.json().path("items").size()).isZero();
    verify(supervisor, times(1)).listBots();
  }

  @Test
  @DisplayName(
      "케이스 24 — 감독을 쓸 수 없음(연결 실패·401·깨진 JSON 은 클라이언트가 같은 갈래로 접는다): 200 · reachable false · bot 모두 null · 작품 읽기 0회")
  void supervisorDown() {
    when(supervisor.listBots()).thenReturn(Reply.of(Outcome.UNAVAILABLE));

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.path("botServer.reachable").asBoolean()).isFalse();
    assertThat(reply.path("botServer.instanceId").isNull()).isTrue();
    assertThat(reply.path("botServer.startedAt").isNull()).isTrue();
    assertThat(uids(reply)).containsExactlyInAnyOrder(A.toString(), B.toString(), C.toString());
    reply.json().path("items").forEach(item -> assertThat(item.path("bot").isNull()).isTrue());
    verify(catalogReader, never()).loadAll(any());
  }

  @Test
  @DisplayName("케이스 25 — X run.status PAUSED: 200 · A bot null · B 그대로 · ERROR 로그에 X botId 와 칸 이름만")
  void shapeOddBotDropped(CapturedOutput output) {
    listing(botX("{\"status\":\"PAUSED\"}"), botY());

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(item(reply, A).path("bot").isNull()).isTrue();
    assertThat(item(reply, B).path("bot").path("botId").asString()).isEqualTo(Y.toString());
    assertThat(output.getAll().lines().filter(line -> line.contains("봇 모양이 다름")))
        .hasSize(1)
        .allSatisfy(
            line ->
                assertThat(line)
                    .contains("ERROR")
                    .contains("botId=" + X)
                    .contains("field=run.status")
                    .doesNotContain("PAUSED"));
  }

  @Test
  @DisplayName(
      "케이스 26 — ① 작품 T 지움: A titleKo null, botId·status 그대로 ② 작품 읽기 실패: A·B 둘 다 null · ERROR")
  void titleNames(CapturedOutput output) {
    listing(botX(RUN_RUNNING), botY());
    deleteTitle(T);

    HttpReply deleted = list();

    assertThat(deleted.status()).isEqualTo(200);
    JsonNode a = item(deleted, A).path("bot");
    assertThat(a.path("titleKo").isNull()).isTrue();
    assertThat(a.path("botId").asString()).isEqualTo(X.toString());
    assertThat(a.path("status").asString()).isEqualTo("RUNNING");
    assertThat(item(deleted, B).path("bot").path("titleKo").asString()).isEqualTo("장송의 프리렌");

    doThrow(new DataAccessResourceFailureException("cowatch DB 순단"))
        .when(catalogReader)
        .loadAll(any());

    HttpReply failed = list();

    assertThat(failed.status()).isEqualTo(200);
    assertThat(item(failed, A).path("bot").path("titleKo").isNull()).isTrue();
    assertThat(item(failed, B).path("bot").path("titleKo").isNull()).isTrue();
    assertThat(item(failed, B).path("bot").path("status").asString()).isEqualTo("OFF");
    assertThat(output.getAll()).contains("ERROR").contains("작품 이름 읽기 실패");
  }

  @Test
  @DisplayName("케이스 27 — 시스템 계정 조회가 터지면 503 upstream-unavailable · 감독 0회")
  void accountReadFailure() {
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(systemAccountRepository)
        .findActive();

    HttpReply reply = list();

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    verifyNoInteractions(supervisor);
  }

  @Test
  @DisplayName("케이스 28 — 목록은 감사·열람 기록을 남기지 않는다")
  void listLeavesNoAudit() {
    listing(botX(RUN_RUNNING), botY());

    assertThat(list().status()).isEqualTo(200);

    assertThat(auditCount()).isZero();
  }

  // ─────────────────────────── 지우기 ───────────────────────────

  @Test
  @DisplayName(
      "케이스 29 — C 지우기(감독 [X, Y]): 200 {} · deleted_at·updated_at = 시계 · 프로필 그대로 · 목록에 C 없음 · 감독 GET 1회")
  void deletes() {
    listing(botX(RUN_RUNNING), botY());
    Map<String, Object> profileBefore =
        coreDb
            .sql(
                "SELECT nickname, nickname_code, updated_at FROM user_profiles WHERE user_id = :id")
            .param("id", userIdOf(C))
            .query()
            .singleRow();

    HttpReply reply = delete(C);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.raw()).isEqualTo("{}");
    verify(supervisor, times(1)).listBots();
    Instant expected = ACCOUNT_CLOCK.truncatedTo(ChronoUnit.MICROS);
    Map<String, Object> row = userRow(C);
    assertThat(((Timestamp) row.get("deleted_at")).toInstant()).isEqualTo(expected);
    assertThat(((Timestamp) row.get("updated_at")).toInstant()).isEqualTo(expected);
    assertThat(
            coreDb
                .sql(
                    "SELECT nickname, nickname_code, updated_at FROM user_profiles WHERE user_id = :id")
                .param("id", userIdOf(C))
                .query()
                .singleRow())
        .isEqualTo(profileBefore);
    assertThat(uids(list())).containsExactly(B.toString(), A.toString());
  }

  @Test
  @DisplayName("케이스 30 — 감사 1행: bot_account.delete · C users.id · C uid · detail 하이큐봇·\"000777\"")
  void deleteAuditRow() {
    listing(botX(RUN_RUNNING), botY());

    assertThat(delete(C).status()).isEqualTo(200);

    assertThat(auditCount()).isEqualTo(1);
    Map<String, Object> row = lastAudit();
    assertThat(row.get("action")).isEqualTo(BotAccountAuditActions.DELETE);
    assertThat(row.get("target_type")).isEqualTo("bot_account");
    assertThat(row.get("target_id")).isEqualTo(userIdOf(C));
    assertThat(row.get("target_label")).isEqualTo(C.toString());
    assertThat(row.get("actor_name")).isEqualTo(KYP);
    JsonNode detail = lastAuditDetail();
    assertThat(detail.propertyNames()).containsExactly("nickname", "nicknameCode");
    assertThat(detail.path("nickname").asString()).isEqualTo("하이큐봇");
    assertThat(detail.path("nicknameCode").isString()).isTrue();
    assertThat(detail.path("nicknameCode").asString()).isEqualTo("000777");
  }

  @Test
  @DisplayName(
      "케이스 31 — 꺼진 봇 Y 의 계정 B 지우기: 200 · 뒤이어 Y 실행은 422 cowatch-bot-account-deleted · core 0회")
  void deleteWithIdleBot() {
    listing(botX(RUN_RUNNING), botY());

    assertThat(delete(B).status()).isEqualTo(200);

    detailing(Y, botY());
    HttpReply run = admin("POST", "/v1/cowatch-bots/" + Y + "/run", "{}");
    assertThat(run.status()).as(run.raw()).isEqualTo(422);
    assertThat(run.type()).isEqualTo("cowatch-bot-account-deleted");
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName(
      "케이스 32 — X RUNNING·OPENING 인 계정 A 지우기: 둘 다 409 cowatch-bot-account-running · deleted_at null · 감사 0행")
  void runningBotBlocksDelete() {
    for (String run : new String[] {RUN_RUNNING, RUN_OPENING}) {
      listing(botX(run), botY());

      HttpReply reply = delete(A);

      assertThat(reply.status()).as(reply.raw()).isEqualTo(409);
      assertThat(reply.type()).isEqualTo("cowatch-bot-account-running");
      assertThat(reply.path("detail").asString()).isEqualTo("the account's bot is running");
    }
    assertThat(userRow(A).get("deleted_at")).isNull();
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 33 — 감독 연결 실패·502(같은 UNAVAILABLE 갈래): 503 bot-server-unavailable · DB 그대로")
  void supervisorDownBlocksDelete() {
    List<Map<String, Object>> before = coreSnapshot();
    when(supervisor.listBots()).thenReturn(Reply.of(Outcome.UNAVAILABLE));

    HttpReply reply = delete(C);

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    assertThat(coreSnapshot()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "케이스 34 — 감독 봇 하나의 userUid 없음·\"x\" 이면 C 지우기도 503 bot-server-unavailable · ERROR · DB 그대로")
  void unreadableUserUidBlocksDelete(CapturedOutput output) {
    List<Map<String, Object>> before = coreSnapshot();
    for (String odd :
        new String[] {
          "{\"botId\":\"%s\"}".formatted(Z), "{\"botId\":\"%s\",\"userUid\":\"x\"}".formatted(Z)
        }) {
      listing(botX(RUN_RUNNING), odd);

      HttpReply reply = delete(C);

      assertThat(reply.status()).as(odd).isEqualTo(503);
      assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    }
    assertThat(coreSnapshot()).isEqualTo(before);
    assertThat(output.getAll().lines().filter(line -> line.contains("field=userUid")))
        .hasSize(2)
        .allSatisfy(line -> assertThat(line).contains("ERROR").contains("botId=" + Z));
  }

  @Test
  @DisplayName(
      "케이스 35 — X run.status PAUSED·없음이면 A 지우기 503 bot-server-unavailable · ERROR · DB 그대로")
  void unreadableStatusBlocksDelete(CapturedOutput output) {
    List<Map<String, Object>> before = coreSnapshot();
    for (String run : new String[] {"{\"status\":\"PAUSED\"}", "{\"connection\":null}"}) {
      listing(botX(run), botY());

      HttpReply reply = delete(A);

      assertThat(reply.status()).as(run).isEqualTo(503);
      assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    }
    assertThat(coreSnapshot()).isEqualTo(before);
    assertThat(output.getAll().lines().filter(line -> line.contains("field=run.status")))
        .hasSize(2)
        .allSatisfy(line -> assertThat(line).contains("ERROR").contains("botId=" + X));
  }

  @Test
  @DisplayName(
      "케이스 36 — 없는 UUID·회원 M·지운 D: 셋 다 404 cowatch-bot-account-not-found · M 행 그대로 · 감사 0행")
  void notFound() {
    listing(botY());
    Map<String, Object> memberBefore = userRow(M);

    for (UUID uid : new UUID[] {UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8affff"), M, D}) {
      HttpReply reply = delete(uid);

      assertThat(reply.status()).as(uid.toString()).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("cowatch-bot-account-not-found");
      assertThat(reply.path("detail").asString()).isEqualTo("bot account not found");
    }
    assertThat(userRow(M)).isEqualTo(memberBefore);
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 37 — 감독 먼저: ① 없는 UUID + 감독 연결 실패 503 ② 회원 M + 감독에 M 봇 RUNNING 409 running")
  void supervisorFirst() {
    when(supervisor.listBots()).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    HttpReply down = delete(UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8affff"));
    assertThat(down.status()).isEqualTo(503);
    assertThat(down.type()).isEqualTo("bot-server-unavailable");

    listing(botJson(Z, M, SETTINGS_S, RUN_RUNNING));
    HttpReply running = delete(M);
    assertThat(running.status()).isEqualTo(409);
    assertThat(running.type()).isEqualTo("cowatch-bot-account-running");
  }

  @Test
  @DisplayName("케이스 38 — 경로 abc·0199a4e7 은 400 uid is invalid · 감독 0회 / C uid 대문자는 200")
  void pathFormat() {
    for (String raw : new String[] {"abc", "0199a4e7"}) {
      HttpReply reply = delete(raw);

      assertThat(reply.status()).as(raw).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
      assertThat(reply.path("detail").asString()).isEqualTo("uid is invalid");
    }
    verifyNoInteractions(supervisor);

    listing();
    HttpReply upper = delete(C.toString().toUpperCase(Locale.ROOT));
    assertThat(upper.status()).as(upper.raw()).isEqualTo(200);
    assertThat(userRow(C).get("deleted_at")).isNotNull();
  }

  @Test
  @DisplayName("케이스 39 — C 지우기 2개 동시: 하나 200·하나 404 · 감사 1행")
  void concurrentDeletes() {
    listing();
    CountDownLatch start = new CountDownLatch(1);
    List<CompletableFuture<HttpReply>> calls = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      calls.add(
          CompletableFuture.supplyAsync(
              () -> {
                try {
                  start.await();
                } catch (InterruptedException exception) {
                  Thread.currentThread().interrupt();
                  throw new IllegalStateException(exception);
                }
                return delete(C);
              }));
    }
    start.countDown();

    List<Integer> statuses =
        calls.stream().map(CompletableFuture::join).map(HttpReply::status).toList();

    assertThat(statuses).containsExactlyInAnyOrder(200, 404);
    assertThat(auditCount(BotAccountAuditActions.DELETE)).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 40 — UPDATE 가 터지면 503 upstream-unavailable · 감사 0행")
  void updateFailure() {
    listing();
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(systemAccountRepository)
        .markDeleted(any(), any());

    HttpReply reply = delete(C);

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(auditCount()).isZero();
    assertThat(userRow(C).get("deleted_at")).isNull();
  }
}
