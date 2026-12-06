package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.cowatchbot.service.BotSettings;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.testsupport.CowatchCoupangPlayLinks;
import com.yris.admin.testsupport.CowatchTvingLinks;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/**
 * 봇 추가 {@code POST /v1/cowatch-bots}(SPEC-FDH-307-admin-be §2 봇 추가·§3.2·§3.8 · 본문과 흐름은 ARCH-FDH-336
 * §5 ①).
 *
 * <p>계정 고르기·첫 RT 갈래는 {@link CowatchBotAccountPickIT}가 본다(SPEC-FDH-336-admin-be 케이스 41~54).
 */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotCreateIT extends CowatchBotIntegrationTest {

  private String forbidden;

  @BeforeEach
  void loadForbiddenWord() throws IOException {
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
  }

  private HttpReply create(String settings) {
    return admin("POST", "/v1/cowatch-bots", createBody(A, settings));
  }

  private HttpReply createS() {
    return create(SETTINGS_S);
  }

  /** 정상 준비 — 감독 목록 빔, core 첫 RT rt1, 감독 202. */
  private void happyPath() {
    listing();
    coreIssues();
    createAccepts();
  }

  private BotSettings sentSettings() {
    ArgumentCaptor<BotSettings> captor = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor).createBot(any(), any(), captor.capture(), any());
    return captor.getValue();
  }

  @Test
  @DisplayName(
      "케이스 14·125·126 — 정상: 200 상세 OPENING, 이름·94화, 호출 순서 작품 → 계정 → 감독 GET → core → 감독 POST")
  void creates(CapturedOutput output) {
    happyPath();

    HttpReply reply = createS();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("run.status").asString()).isEqualTo("OPENING");
    assertThat(reply.path("account.nickname").asString()).isEqualTo("진격봇");
    assertThat(reply.path("title.titleKo").asString()).isEqualTo("진격의 거인");
    assertThat(reply.path("playableCount").asInt()).isEqualTo(94);
    assertThat(reply.path("botId").asString()).isEqualTo(X.toString());
    assertThat(reply.path("botServer.reachable").asBoolean()).isTrue();
    assertThat(reply.path("botServer.instanceId").asString()).isEqualTo(INSTANCE);
    assertThat(reply.path("botServer.startedAt").isNull()).isTrue();
    InOrder order = inOrder(catalogReader, memberReader, supervisor, coreTokenClient);
    order.verify(catalogReader).load(T);
    order.verify(memberReader).findState(A);
    order.verify(supervisor).listBots();
    order.verify(coreTokenClient).issue(A);
    order.verify(supervisor).createBot(eq(A), eq(RT1), any(), eq(KYP));
    verify(coreTokenClient, times(1)).issue(any());
    assertNoSecrets(reply);
    assertThat(output.getAll()).doesNotContain(RT1).doesNotContain(SUPERVISOR_TOKEN);
  }

  @Test
  @DisplayName("케이스 15 — 감독 요청: userUid A · rt1 · 제목 공백 걷음 · actor 는 세션(본문 actor 무시)")
  void passesToSupervisor() {
    happyPath();
    String settings = settings(T, T_S1E1, T_S4E35, "  진격의 거인 정주행 ", WAIT_NOTICE);

    HttpReply reply =
        admin(
            "POST",
            "/v1/cowatch-bots",
            "{\"accountUid\":\"%s\",\"settings\":%s,\"actor\":\"admin-evil\"}"
                .formatted(A, settings));

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    verify(supervisor).createBot(eq(A), eq(RT1), any(), eq(KYP));
    assertThat(sentSettings().roomTitle()).isEqualTo("진격의 거인 정주행");
  }

  @Test
  @DisplayName("케이스 16 — 설정 검사가 먼저: 금칙어 제목은 422 roomTitle · 감독·core 0회")
  void settingsBeforeSupervisor() {
    HttpReply reply = create(settings(T, T_S1E1, T_S4E35, "정주행 " + forbidden, WAIT_NOTICE));

    assertThat(reply.status()).isEqualTo(422);
    assertThat(reply.type()).isEqualTo("cowatch-bot-settings-invalid");
    assertThat(reply.path("field").asString()).isEqualTo("roomTitle");
    assertThat(reply.path("reason").asString()).isEqualTo("ROOM_TITLE_REJECTED");
    assertThat(reply.raw()).doesNotContain(forbidden);
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName("케이스 18 — 감독 GET /bots 시간 초과는 503 bot-server-unavailable · core 0회")
  void supervisorDownBeforeCore() {
    supervisorDown();

    HttpReply reply = createS();

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName("케이스 19 — 감독 목록에 계정 A 봇이 RUNNING·OFF 로 있으면 둘 다 409 account-in-use · core 0회")
  void accountInUseBeforeCore() {
    for (String run : new String[] {RUN_RUNNING, runOff("ADMIN")}) {
      listing(botX(run));

      HttpReply reply = createS();

      assertThat(reply.status()).isEqualTo(409);
      assertThat(reply.type()).isEqualTo("cowatch-bot-account-in-use");
    }
    verifyNoInteractions(coreTokenClient);
  }

  @Test
  @DisplayName("케이스 25·26 — 감독 POST /bots 시간 초과·500 bot-start-failed 는 503 · 감사 0행")
  void supervisorFailsAfterCore() {
    listing();
    coreIssues();
    when(supervisor.createBot(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.UNAVAILABLE));

    HttpReply reply = createS();

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 27 — 감독 GET 통과 뒤 POST /bots 409 bot-account-in-use 는 409")
  void raceOnSameAccount() {
    listing();
    coreIssues();
    when(supervisor.createBot(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.ACCOUNT_IN_USE));

    HttpReply reply = createS();

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("cowatch-bot-account-in-use");
  }

  @Test
  @DisplayName("케이스 28 — 감사 쓰기가 터져도 200 · 카운터 yris.audit.record.failed{target_type=cowatch_bot} +1")
  void auditFailureKeepsOperation() {
    happyPath();
    doThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .when(adminAuditLogRepository)
        .save(any());
    double before = failedCount();

    HttpReply reply = createS();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(failedCount()).isEqualTo(before + 1);
  }

  private double failedCount() {
    var counter =
        meterRegistry.find(AuditRecorder.FAILURE_METER).tag("target_type", "cowatch_bot").counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName(
      "케이스 29 — 감사 1행: create · cowatch_bot · A users.id · A uid · admin-example · detail 키 셋 · 값 없음")
  void auditRow() {
    happyPath();

    assertThat(createS().status()).isEqualTo(200);

    assertThat(auditCount()).isEqualTo(1);
    Map<String, Object> row = lastAudit();
    assertThat(row.get("action")).isEqualTo("cowatch_bot.create");
    assertThat(row.get("target_type")).isEqualTo("cowatch_bot");
    assertThat(row.get("target_id")).isEqualTo(userIdOf(A));
    assertThat(row.get("target_label")).isEqualTo(A.toString());
    assertThat(row.get("actor_name")).isEqualTo(KYP);
    JsonNode detail = lastAuditDetail();
    assertThat(detail.propertyNames()).containsExactlyInAnyOrder("botId", "instanceId", "settings");
    assertThat(detail.path("botId").asString()).isEqualTo(X.toString());
    assertThat(detail.path("instanceId").asString()).isEqualTo(INSTANCE);
    assertThat(detail.path("settings"))
        .isEqualTo(json(objectMapper.writeValueAsString(sentSettings())));
    assertThat((String) row.get("detail")).doesNotContain(RT1);
  }

  @Test
  @DisplayName("케이스 30 — 감독 202 뒤 감사 대상 번호 findState 만 터지면 200 · 감사 1행 · target_id null · WARN 로그")
  void auditWithoutTargetId(CapturedOutput output) {
    happyPath();
    // 첫 findState 는 계정 읽기(SPEC-FDH-336-admin-be §3.4), 둘째가 감사 대상 번호다 — 둘째에만 넣는다.
    doCallRealMethod()
        .doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(memberReader)
        .findState(any());

    assertThat(createS().status()).isEqualTo(200);

    assertThat(auditCount()).isEqualTo(1);
    assertThat(lastAudit().get("target_id")).isNull();
    assertThat(output.getAll()).contains("WARN").contains("target_id 를 비운다");
  }

  @Test
  @DisplayName("케이스 31(봇 추가) — 감독 202 뒤 이름 읽기가 터지면 200 · 이름·회차 번호 null · id 그대로 · 감사 1행 · ERROR")
  void namesFailAfterCreate(CapturedOutput output) {
    happyPath();
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(memberReader)
        .findProfiles(any());
    doThrow(new DataAccessResourceFailureException("cowatch DB 순단"))
        .when(catalogReader)
        .loadAll(any());

    HttpReply reply = createS();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("account.uid").asString()).isEqualTo(A.toString());
    assertThat(reply.path("account.nickname").isNull()).isTrue();
    assertThat(reply.path("account.nicknameCode").isNull()).isTrue();
    assertThat(reply.path("title.titleKo").isNull()).isTrue();
    for (String end : new String[] {"start", "end"}) {
      assertThat(reply.path("range." + end + ".seasonNumber").isNull()).isTrue();
      assertThat(reply.path("range." + end + ".episodeNumber").isNull()).isTrue();
      assertThat(reply.path("range." + end + ".titleKo").isNull()).isTrue();
    }
    assertThat(reply.path("range.start.cowatchEpisodeId").asLong()).isEqualTo(T_S1E1);
    assertThat(reply.path("range.end.cowatchEpisodeId").asLong()).isEqualTo(T_S4E35);
    assertThat(auditCount(com.yris.admin.cowatchbot.service.CowatchBotAuditActions.CREATE))
        .isEqualTo(1);
    assertThat(output.getAll()).contains("ERROR").contains("이름 읽기 실패");
  }

  @Test
  @DisplayName("케이스 32(봇 추가) — waitNotice 가 없거나 null 이면 감독이 받은 값은 §3.3 기본값")
  void defaultsWaitNotice() {
    happyPath();
    String base = settings(T, T_S1E1, T_S4E35, "진격의 거인 정주행", "null");
    String missing = base.replace(",\"waitNotice\":null", "");

    for (String settings : new String[] {missing, base}) {
      assertThat(create(settings).status()).isEqualTo(200);
    }

    ArgumentCaptor<BotSettings> captor = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor, times(2)).createBot(any(), any(), captor.capture(), any());
    assertThat(captor.getAllValues())
        .allSatisfy(
            sent -> assertThat(sent.waitNotice()).isEqualTo(BotSettings.WaitNotice.DEFAULT));
  }

  @Test
  @DisplayName("케이스 35 — 비공개 작품 H 는 422 cowatchTitleId · TITLE_NOT_PUBLISHED")
  void unpublishedTitle() {
    HttpReply reply = create(settings(H, H_S1E1, H_S1E1, "하이큐 정주행", WAIT_NOTICE));

    assertThat(reply.status()).isEqualTo(422);
    assertThat(reply.path("field").asString()).isEqualTo("cowatchTitleId");
    assertThat(reply.path("reason").asString()).isEqualTo("TITLE_NOT_PUBLISHED");
  }

  @Test
  @DisplayName("케이스 36 — 없는 작품 999·지운 작품은 둘 다 TITLE_NOT_PUBLISHED")
  void missingOrDeletedTitle() {
    assertThat(create(settings(999, 1, 1, "없음", WAIT_NOTICE)).path("reason").asString())
        .isEqualTo("TITLE_NOT_PUBLISHED");
    deleteTitle(F);
    assertThat(create(settings(F, F_S1E1, F_S1E3, "프리렌", WAIT_NOTICE)).path("reason").asString())
        .isEqualTo("TITLE_NOT_PUBLISHED");
  }

  @Test
  @DisplayName("케이스 38 — 지운 끝 회차는 422 endCowatchEpisodeId · EPISODE_NOT_IN_TITLE")
  void deletedEndEpisode() {
    deleteEpisode(T_S4E35);

    HttpReply reply = createS();

    assertThat(reply.status()).isEqualTo(422);
    assertThat(reply.path("field").asString()).isEqualTo("endCowatchEpisodeId");
    assertThat(reply.path("reason").asString()).isEqualTo("EPISODE_NOT_IN_TITLE");
  }

  @Test
  @DisplayName("케이스 41 — F S1E1~S1E3(중간 회차 링크 없음)은 200 · playableCount 2")
  void unlinkedMiddleEpisode() {
    happyPath();

    HttpReply reply = create(settings(F, F_S1E1, F_S1E3, "프리렌 정주행", WAIT_NOTICE));

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("playableCount").asInt()).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 51 — 다음 화 문구 \"\"·\"   \"는 통과하고 감독이 받은 값은 \"\"")
  void emptyNoticeText() {
    happyPath();
    for (String text : new String[] {"", "   "}) {
      String notice =
          "{\"leadSec\":120,\"nextEpisodeText\":\"%s\",\"finalEpisodeText\":\"끝\"}".formatted(text);
      assertThat(create(settings(T, T_S1E1, T_S4E35, "진격", notice)).status()).isEqualTo(200);
    }

    ArgumentCaptor<BotSettings> captor = ArgumentCaptor.forClass(BotSettings.class);
    verify(supervisor, times(2)).createBot(any(), any(), captor.capture(), any());
    assertThat(captor.getAllValues())
        .allSatisfy(sent -> assertThat(sent.waitNotice().nextEpisodeText()).isEmpty());
  }

  @Test
  @DisplayName("케이스 133(봇 추가) — 모양 다른 봇: 계정 A 면 409·core 0회, 계정 B 면 200·core 1회")
  void shapeOddBotsStillCount() {
    String paused = "{\"status\":\"PAUSED\"}";
    listing(botJson(Y, A, SETTINGS_S, paused));

    HttpReply conflict = createS();

    assertThat(conflict.type()).isEqualTo("cowatch-bot-account-in-use");
    verifyNoInteractions(coreTokenClient);

    listing(botJson(Y, B, SETTINGS_S, paused));
    coreIssues();
    createAccepts();
    assertThat(createS().status()).isEqualTo(200);
    verify(coreTokenClient, times(1)).issue(any());
  }

  @Test
  @DisplayName("케이스 134(봇 추가) — userUid 없음·\"x\"인 봇이 있으면 503 · core 0회 · ERROR")
  void unreadableUserUid(CapturedOutput output) {
    for (String bot :
        new String[] {
          "{\"botId\":\"%s\"}".formatted(Y), "{\"botId\":\"%s\",\"userUid\":\"x\"}".formatted(Y)
        }) {
      listing(bot);

      HttpReply reply = createS();

      assertThat(reply.status()).isEqualTo(503);
      assertThat(reply.type()).isEqualTo("bot-server-unavailable");
    }
    verifyNoInteractions(coreTokenClient);
    assertThat(output.getAll()).contains("ERROR").contains("field=userUid");
  }

  @Test
  @DisplayName("봇 추가 작품 읽기 DB 실패는 503 upstream-unavailable · 감독·core 0회")
  void catalogFailureBeforeCore() {
    doThrow(new DataAccessResourceFailureException("cowatch DB 순단"))
        .when(catalogReader)
        .load(anyLong());

    HttpReply reply = createS();

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    verifyNoInteractions(supervisor, coreTokenClient);
  }

  /** 설정 원문 끝에 {@code provider}를 붙인다. */
  private static String withProvider(String settings, String provider) {
    return settings.strip().replaceFirst("}$", ",\"provider\":\"" + provider + "\"}");
  }

  /** T S1E1~S1E4(49~52)에 TVING 링크. */
  private void insertTvingS1() {
    for (long episode = T_S1E1; episode <= T_S1E1 + 3; episode++) {
      CowatchTvingLinks.insert(cowatchDb, T, episode, "E0033000%02d".formatted(episode - 48), 1440);
    }
  }

  @Test
  @DisplayName(
      "A49 — settings.provider TVING, 1기 1~4화: 감독 본문 TVING · 상세 settings.provider TVING · playableCount 4")
  void createsTvingBot() {
    happyPath();
    insertTvingS1();

    HttpReply reply =
        create(withProvider(settings(T, T_S1E1, T_S4E35, "주술회전 정주행", WAIT_NOTICE), "TVING"));

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(sentSettings().provider()).isEqualTo(Provider.TVING);
    assertThat(reply.path("settings.provider").asString()).isEqualTo("TVING");
    assertThat(reply.path("playableCount").asInt()).as("TVING 링크 있는 회차 수").isEqualTo(4);
  }

  @Test
  @DisplayName(
      "cowatch-extension#66 — settings.provider COUPANG_PLAY, 1기 1~4화: 감독 본문 COUPANG_PLAY · playableCount 4")
  void createsCoupangPlayBot() {
    happyPath();
    for (long episode = T_S1E1; episode <= T_S1E1 + 3; episode++) {
      CowatchCoupangPlayLinks.insert(
          cowatchDb, T, episode, CowatchCoupangPlayLinks.videoId(episode), 1440);
    }

    HttpReply reply =
        create(withProvider(settings(T, T_S1E1, T_S4E35, "주술회전 정주행", WAIT_NOTICE), "COUPANG_PLAY"));

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(sentSettings().provider()).isEqualTo(Provider.COUPANG_PLAY);
    assertThat(reply.path("settings.provider").asString()).isEqualTo("COUPANG_PLAY");
    assertThat(reply.path("playableCount").asInt()).as("쿠팡플레이 링크 있는 회차 수").isEqualTo(4);
  }

  @Test
  @DisplayName(
      "A49 — TVING 시작 회차에 TVING 링크가 없으면 422 START_EPISODE_UNLINKED, 만들기 provider 없음은 NETFLIX")
  void validatesTvingStart() {
    happyPath();
    insertTvingS1();

    HttpReply unlinked =
        create(withProvider(settings(T, T_S1E8, T_S4E35, "주술회전 정주행", WAIT_NOTICE), "TVING"));
    assertThat(unlinked.status()).as(unlinked.raw()).isEqualTo(422);
    assertThat(unlinked.path("reason").asString()).isEqualTo("START_EPISODE_UNLINKED");
    assertThat(unlinked.path("field").asString()).isEqualTo("startCowatchEpisodeId");

    HttpReply netflix = createS();
    assertThat(netflix.status()).as(netflix.raw()).isEqualTo(200);
    assertThat(sentSettings().provider()).isEqualTo(Provider.NETFLIX);
    assertThat(netflix.path("settings.provider").asString()).isEqualTo("NETFLIX");
    assertThat(netflix.path("playableCount").asInt()).isEqualTo(94);
  }
}
