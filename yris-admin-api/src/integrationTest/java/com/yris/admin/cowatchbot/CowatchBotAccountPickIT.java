package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import com.yris.admin.cowatchbot.service.SystemTokenOutcome;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 봇 추가·실행의 계정 고르기·core 첫 RT(SPEC-FDH-336-admin-be §2 봇 추가·실행·§3.3~§3.5) — 케이스 41~54·59·70·73.
 *
 * <p>공통 준비 A·B·C(시스템)에 D(지운 시스템)·M(회원)을 더한다. 봇 X = 계정 A·설정 S, Y = 계정 B.
 */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotAccountPickIT extends CowatchBotIntegrationTest {

  private static final UUID UNKNOWN = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8affff");

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  RequestMappingHandlerMapping handlerMapping;

  @BeforeEach
  void prepareAccounts() {
    insertDeletedAccountD();
    insertMemberM();
  }

  private HttpReply create(UUID account) {
    return admin("POST", "/v1/cowatch-bots", createBody(account, SETTINGS_S));
  }

  private HttpReply createRaw(String body) {
    return admin("POST", "/v1/cowatch-bots", body);
  }

  private HttpReply run(UUID botId, String body) {
    return admin("POST", "/v1/cowatch-bots/" + botId + "/run", body);
  }

  private void startAccepts() {
    when(supervisor.startBot(any(), any())).thenReturn(accepted(botX(RUN_OPENING)));
  }

  // ─────────────────────────── 봇 추가 ───────────────────────────

  @Test
  @DisplayName(
      "케이스 41 — A + S, 감독 []: 200 상세 · 작품 → 계정 → 감독 GET → core(A) → 감독 POST(A, rt1) · core 1회 · 감사 create A users.id")
  void createsWithSystemAccount() {
    listing();
    coreIssues();
    createAccepts();

    HttpReply reply = create(A);

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("botId").asString()).isEqualTo(X.toString());
    InOrder order = inOrder(catalogReader, memberReader, supervisor, coreTokenClient);
    order.verify(catalogReader).load(T);
    order.verify(memberReader).findState(A);
    order.verify(supervisor).listBots();
    order.verify(coreTokenClient).issue(A);
    order.verify(supervisor).createBot(eq(A), eq(RT1), any(), eq(KYP));
    verify(coreTokenClient, times(1)).issue(any());
    assertThat(auditCount(CowatchBotAuditActions.CREATE)).isEqualTo(1);
    assertThat(lastAudit().get("target_id")).isEqualTo(userIdOf(A));
  }

  @Test
  @DisplayName("케이스 42 — accountUid 가 A 대문자 정식 표기여도 200 · core·감독에 소문자 A")
  void upperCaseAccountUid() {
    listing();
    coreIssues();
    createAccepts();

    HttpReply reply =
        createRaw(
            "{\"accountUid\":\"%s\",\"settings\":%s}"
                .formatted(A.toString().toUpperCase(Locale.ROOT), SETTINGS_S));

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    verify(coreTokenClient).issue(A);
    verify(supervisor).createBot(eq(A), eq(RT1), any(), eq(KYP));
    assertThat(A.toString()).isEqualTo(A.toString().toLowerCase(Locale.ROOT));
  }

  @Test
  @DisplayName(
      "케이스 43·54 — accountUid 없음·null·3·\"abc\": 넷 다 400 accountUid is invalid · 작품 읽기·감독·core 0회 · 옛 칸 없음")
  void accountUidFormat() {
    for (String accountUid : new String[] {null, "null", "3", "\"abc\""}) {
      String body =
          accountUid == null
              ? "{\"settings\":%s}".formatted(SETTINGS_S)
              : "{\"accountUid\":%s,\"settings\":%s}".formatted(accountUid, SETTINGS_S);

      HttpReply reply = createRaw(body);

      assertThat(reply.status()).as(body).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
      assertThat(reply.path("detail").asString()).isEqualTo("accountUid is invalid");
      assertNoLegacyFields(reply);
    }
    verifyNoInteractions(catalogReader, supervisor, coreTokenClient);
  }

  @Test
  @DisplayName("케이스 45 — 없는 UUID + 제목 금칙어: 422 cowatch-bot-settings-invalid · 계정 읽기 0회")
  void settingsBeforeAccount() throws IOException {
    String forbidden = firstForbiddenWord();

    HttpReply reply =
        admin(
            "POST",
            "/v1/cowatch-bots",
            createBody(UNKNOWN, settings(T, T_S1E1, T_S4E35, "정주행 " + forbidden, WAIT_NOTICE)));

    assertThat(reply.status()).isEqualTo(422);
    assertThat(reply.type()).isEqualTo("cowatch-bot-settings-invalid");
    verify(memberReader, never()).findState(any());
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName(
      "케이스 46·54 — 없는 UUID·회원 M: 둘 다 404 cowatch-bot-account-not-found · 감독·core 0회 · 옛 칸 없음")
  void unknownOrMemberAccount() {
    for (UUID account : new UUID[] {UNKNOWN, M}) {
      HttpReply reply = create(account);

      assertThat(reply.status()).as(account.toString()).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("cowatch-bot-account-not-found");
      assertNoLegacyFields(reply);
    }
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName("케이스 47·54 — 지운 D: 422 cowatch-bot-account-deleted · 감독·core 0회 · 옛 칸 없음")
  void deletedAccount() {
    HttpReply reply = create(D);

    assertThat(reply.status()).isEqualTo(422);
    assertThat(reply.type()).isEqualTo("cowatch-bot-account-deleted");
    assertThat(reply.path("detail").asString()).isEqualTo("bot account was deleted");
    assertNoLegacyFields(reply);
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName("케이스 48 — 계정 읽기 findState 가 터지면 503 upstream-unavailable · 감독 0회")
  void accountReadFailure() {
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .doCallRealMethod()
        .when(memberReader)
        .findState(any());

    HttpReply reply = create(A);

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName("케이스 73 — B 로 봇 추가, 감독에 Y(B, OFF): 409 cowatch-bot-account-in-use · core 0회")
  void accountAlreadyUsed() {
    listing(botJson(Y, B, SETTINGS_S, runOff("ADMIN")));

    HttpReply reply = create(B);

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("cowatch-bot-account-in-use");
    verifyNoInteractions(coreTokenClient);
  }

  // ─────────────────────────── 실행 ───────────────────────────

  @Test
  @DisplayName("케이스 49 — X OFF(A), 본문 {}: 200 · 감독 GET → 계정(A) → core(A) → start(rt1) · 감사 run")
  void runsWithSystemAccount() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts();

    HttpReply reply = run(X, "{}");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    InOrder order = inOrder(supervisor, memberReader, coreTokenClient);
    order.verify(supervisor).getBot(X);
    order.verify(memberReader).findState(A);
    order.verify(coreTokenClient).issue(A);
    order.verify(supervisor).startBot(X, RT1);
    assertThat(auditCount(CowatchBotAuditActions.RUN)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "케이스 50 — X userUid ① 없는 UUID ② M ③ D: ①② 404 not-found ③ 422 deleted · 셋 다 core·start 0회")
  void runAccountStates() {
    Object[][] cases = {
      {UNKNOWN, 404, "cowatch-bot-account-not-found"},
      {M, 404, "cowatch-bot-account-not-found"},
      {D, 422, "cowatch-bot-account-deleted"}
    };
    for (Object[] row : cases) {
      detailing(X, botJson(X, (UUID) row[0], SETTINGS_S, runOff("ADMIN")));

      HttpReply reply = run(X, "{}");

      assertThat(reply.status()).as(row[0].toString()).isEqualTo(row[1]);
      assertThat(reply.type()).isEqualTo(row[2]);
    }
    verifyNoInteractions(coreTokenClient);
    verify(supervisor, never()).startBot(any(), any());
  }

  @Test
  @DisplayName("케이스 51 — 본문 {\"refreshToken\":\"x\"}: 200 · start 에 rt1(옛 칸은 읽지 않는다)")
  void ignoresLegacyRunField() {
    detailing(X, botX(runOff("ADMIN")));
    coreIssues();
    startAccepts();

    HttpReply reply = run(X, "{\"refreshToken\":\"x\"}");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    verify(supervisor).startBot(X, RT1);
  }

  @Test
  @DisplayName(
      "케이스 52·54 — 봇 추가·실행에서 core AccountGone: 둘 다 422 deleted · 감독 POST·start 0회 · 감사 0행 · 옛 칸 없음")
  void coreSaysGone() {
    listing();
    detailing(X, botX(runOff("ADMIN")));
    coreAnswers(new SystemTokenOutcome.AccountGone());

    for (HttpReply reply : new HttpReply[] {create(A), run(X, "{}")}) {
      assertThat(reply.status()).as(reply.raw()).isEqualTo(422);
      assertThat(reply.type()).isEqualTo("cowatch-bot-account-deleted");
      assertNoLegacyFields(reply);
    }
    verify(supervisor, never()).createBot(any(), any(), any(), any());
    verify(supervisor, never()).startBot(any(), any());
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName(
      "케이스 53·54 — 봇 추가·실행에서 core Unavailable: 둘 다 503 upstream-unavailable · core 1회씩 · 감독 POST·start 0회 · 옛 칸 없음")
  void coreUnavailable() {
    listing();
    detailing(X, botX(runOff("ADMIN")));
    coreAnswers(new SystemTokenOutcome.Unavailable("503"));

    HttpReply created = create(A);
    verify(coreTokenClient, times(1)).issue(any());
    HttpReply ran = run(X, "{}");
    verify(coreTokenClient, times(2)).issue(any());

    for (HttpReply reply : new HttpReply[] {created, ran}) {
      assertThat(reply.status()).as(reply.raw()).isEqualTo(503);
      assertThat(reply.type()).isEqualTo("upstream-unavailable");
      assertNoLegacyFields(reply);
    }
    verify(supervisor, never()).createBot(any(), any(), any(), any());
    verify(supervisor, never()).startBot(any(), any());
  }

  // ─────────────────────────── 토큰·옛 경로 ───────────────────────────

  @Test
  @DisplayName("케이스 59 — 41·49 실행: 응답 본문·로그·감사 detail 에 rt1 이 없다")
  void tokenNeverLeaks(CapturedOutput output) {
    listing();
    coreIssues();
    createAccepts();
    detailing(X, botX(runOff("ADMIN")));
    startAccepts();

    HttpReply created = create(A);
    HttpReply ran = run(X, "{}");

    assertThat(created.status()).isEqualTo(200);
    assertThat(ran.status()).isEqualTo(200);
    assertNoSecrets(created);
    assertNoSecrets(ran);
    assertThat(output.getAll()).doesNotContain(RT1).doesNotContain("rt1-system-account-payload");
    List<String> details =
        adminDb.sql("SELECT detail::text FROM admin_audit_log").query(String.class).list();
    assertThat(details).hasSize(2).allSatisfy(detail -> assertThat(detail).doesNotContain(RT1));
  }

  @Test
  @DisplayName("케이스 70 — 세션 있는 POST /v1/cowatch-bots/logins 는 매핑 없음(404·405) · 서비스 0회 · 매핑 목록에 없음")
  void legacyLoginsPathIsGone() {
    HttpReply logins = admin("POST", "/v1/cowatch-bots/logins", "{\"refreshToken\":\"x\"}");

    assertThat(logins.status()).as(logins.raw()).isIn(404, 405);
    verifyNoInteractions(supervisor, coreTokenClient, catalogReader);
    verify(memberReader, never()).findState(any());
    List<String> patterns = new ArrayList<>();
    for (var info : handlerMapping.getHandlerMethods().keySet()) {
      patterns.addAll(info.getPatternValues());
    }
    assertThat(patterns).doesNotContain("/v1/cowatch-bots/logins").contains("/v1/cowatch-bots");
  }

  private static String firstForbiddenWord() throws IOException {
    try (InputStream in =
        new ClassPathResource("cowatchbot/moderation/forbidden-words.txt").getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8)
          .lines()
          .map(String::strip)
          .filter(line -> !line.isEmpty() && !line.startsWith("#"))
          .findFirst()
          .orElseThrow();
    }
  }
}
