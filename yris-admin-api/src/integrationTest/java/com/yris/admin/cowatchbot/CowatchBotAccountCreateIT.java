package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.cowatchbot.service.BotAccountAuditActions;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/**
 * 봇 시스템 계정 만들기 {@code POST /v1/cowatch-bot-accounts}(SPEC-FDH-336-admin-be §2 계정 만들기·§3.2·§5.2) —
 * 케이스 1~6·8~17.
 *
 * <p>시계는 {@code 2026-10-24T01:10:00.123456789Z}다 — 만든 시각은 마이크로초로 잘린다. 케이스 7(본문 JSON 아님·깨짐)은 {@code
 * CowatchBotAccountControllerTest} 슬라이스가 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotAccountCreateIT extends CowatchBotIntegrationTest {

  @Override
  Instant startInstant() {
    return ACCOUNT_CLOCK;
  }

  private HttpReply create(String nickname) {
    return createBody("{\"nickname\":%s}".formatted(objectMapper.writeValueAsString(nickname)));
  }

  private HttpReply createBody(String body) {
    return admin("POST", "/v1/cowatch-bot-accounts", body);
  }

  private long usersCount() {
    return coreDb.sql("SELECT count(*) FROM users").query(Long.class).single();
  }

  private Map<String, Object> userRow(String uid) {
    return coreDb
        .sql(
            """
            SELECT id, kind, name, profile_image_url, created_at, updated_at, deleted_at
              FROM users WHERE uid = :uid
            """)
        .param("uid", UUID.fromString(uid))
        .query()
        .singleRow();
  }

  private Map<String, Object> profileRow(long userId) {
    return coreDb
        .sql(
            """
            SELECT nickname, nickname_code, birth_date, country_code, gender, profile_image_url,
                   created_at, updated_at
              FROM user_profiles WHERE user_id = :userId
            """)
        .param("userId", userId)
        .query()
        .singleRow();
  }

  private long rowsOf(String table, long userId) {
    return coreDb
        .sql("SELECT count(*) FROM " + table + " WHERE user_id = :userId")
        .param("userId", userId)
        .query(Long.class)
        .single();
  }

  private static Instant instantOf(Object timestamp) {
    return ((Timestamp) timestamp).toInstant();
  }

  @Test
  @DisplayName("케이스 1 — 진격봇: 200 · 키 다섯 · bot null · uid 소문자 UUID v7 · 코드 6자리 · createdAt 마이크로초")
  void creates() {
    HttpReply reply = create("진격봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.json().propertyNames())
        .containsExactly("uid", "nickname", "nicknameCode", "createdAt", "bot");
    assertThat(reply.path("bot").isNull()).isTrue();
    String uid = reply.path("uid").asString();
    assertThat(uid).isEqualTo(uid.toLowerCase(Locale.ROOT));
    assertThat(UUID.fromString(uid).version()).isEqualTo(7);
    assertThat(reply.path("nickname").asString()).isEqualTo("진격봇");
    assertThat(reply.path("nicknameCode").asString()).matches("\\d{6}");
    assertThat(reply.path("createdAt").asString()).isEqualTo("2026-10-24T01:10:00.123456Z");
  }

  @Test
  @DisplayName(
      "케이스 2 — 행: users SYSTEM·이름·사진 null·두 시각 = createdAt · 프로필 닉네임·코드·나머지 null · 자격 증명·이메일·동의 0행")
  void writesRows() {
    HttpReply reply = create("진격봇");
    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    Instant createdAt = Instant.parse(reply.path("createdAt").asString());

    Map<String, Object> user = userRow(reply.path("uid").asString());
    assertThat(user.get("kind")).isEqualTo("SYSTEM");
    assertThat(user.get("name")).isEqualTo("진격봇");
    assertThat(user.get("profile_image_url")).isNull();
    assertThat(user.get("deleted_at")).isNull();
    assertThat(instantOf(user.get("created_at"))).isEqualTo(createdAt);
    assertThat(instantOf(user.get("updated_at"))).isEqualTo(createdAt);

    long userId = (Long) user.get("id");
    Map<String, Object> profile = profileRow(userId);
    assertThat(profile.get("nickname")).isEqualTo("진격봇");
    assertThat(String.format("%06d", ((Number) profile.get("nickname_code")).longValue()))
        .isEqualTo(reply.path("nicknameCode").asString());
    assertThat(profile.get("birth_date")).isNull();
    assertThat(profile.get("country_code")).isNull();
    assertThat(profile.get("gender")).isNull();
    assertThat(profile.get("profile_image_url")).isNull();
    assertThat(instantOf(profile.get("created_at"))).isEqualTo(createdAt);
    assertThat(instantOf(profile.get("updated_at"))).isEqualTo(createdAt);

    assertThat(rowsOf("credential", userId)).isZero();
    assertThat(rowsOf("user_email", userId)).isZero();
    assertThat(rowsOf("user_policy_consent", userId)).isZero();
  }

  @Test
  @DisplayName("케이스 3·4 — 공백(\"진격봇 왕자\"·\"  진격봇 \"·\"   \")·제어 문자(개행·벨)는 다듬지 않고 그대로 저장·응답")
  void keepsNicknameAsIs() {
    for (String nickname : new String[] {"진격봇 왕자", "  진격봇 ", "   ", "진격\n봇", "a\u0007"}) {
      HttpReply reply = create(nickname);

      assertThat(reply.status()).as("[%s] %s", nickname, reply.raw()).isEqualTo(200);
      assertThat(reply.path("nickname").asString()).isEqualTo(nickname);
      long userId = (Long) userRow(reply.path("uid").asString()).get("id");
      assertThat(profileRow(userId).get("nickname")).isEqualTo(nickname);
    }
  }

  @Test
  @DisplayName("케이스 5 — 길이 경계 \"\"·1자·50자·51자·이모지 50개·51개 → 400·200·200·400·200·400, 400 은 행 수 그대로")
  void lengthBoundaries() {
    Object[][] cases = {
      {"", 400},
      {"가", 200},
      {"가".repeat(50), 200},
      {"가".repeat(51), 400},
      {"😀".repeat(50), 200},
      {"😀".repeat(51), 400}
    };
    for (Object[] row : cases) {
      String nickname = (String) row[0];
      long before = usersCount();

      HttpReply reply = create(nickname);

      assertThat(reply.status())
          .as("%d자", nickname.codePointCount(0, nickname.length()))
          .isEqualTo(row[1]);
      if ((int) row[1] == 400) {
        assertThat(reply.type()).isEqualTo("invalid-request");
        assertThat(reply.path("detail").asString()).isEqualTo("nickname is invalid");
        assertThat(usersCount()).isEqualTo(before);
      } else {
        assertThat(reply.path("nickname").asString()).isEqualTo(nickname);
      }
    }
  }

  @Test
  @DisplayName(
      "케이스 6 — nickname 없음·null·3·[\"a\"]·본문 [] 은 400 invalid-request nickname is invalid · 행 수 그대로")
  void bodyShape() {
    long before = usersCount();
    for (String body :
        new String[] {
          "{}", "{\"nickname\":null}", "{\"nickname\":3}", "{\"nickname\":[\"a\"]}", "[]"
        }) {
      HttpReply reply = createBody(body);

      assertThat(reply.status()).as(body).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
      assertThat(reply.path("detail").asString()).isEqualTo("nickname is invalid");
    }
    assertThat(usersCount()).isEqualTo(before);
  }

  @Test
  @DisplayName("케이스 8 — 같은 닉네임 진격봇 두 번: 둘 다 200 · 코드가 다름 · 새 users 2행")
  void sameNicknameTwice() {
    long before = usersCount();

    HttpReply first = create("진격봇");
    HttpReply second = create("진격봇");

    assertThat(first.status()).isEqualTo(200);
    assertThat(second.status()).isEqualTo(200);
    assertThat(first.path("nicknameCode").asString())
        .isNotEqualTo(second.path("nicknameCode").asString());
    assertThat(usersCount()).isEqualTo(before + 2);
  }

  @Test
  @DisplayName("케이스 9 — drawCode 가 4213(A 가 씀) 뒤 118402: 200 · nicknameCode 118402")
  void redrawsTakenCode() {
    doReturn(4213, 118_402).when(nicknameRules).drawCode();

    HttpReply reply = create("진격봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("nicknameCode").asString()).isEqualTo("118402");
    verify(nicknameRules, times(2)).drawCode();
  }

  @Test
  @DisplayName("케이스 10 — drawCode 가 5번 모두 쓰인 코드: 500 · 새 users 0행")
  void exhaustsCodes() {
    doReturn(4213).when(nicknameRules).drawCode();
    long before = usersCount();

    HttpReply reply = create("진격봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(500);
    assertThat(usersCount()).isEqualTo(before);
    verify(nicknameRules, times(5)).drawCode();
  }

  @Test
  @DisplayName("케이스 11 — 겹침 조회가 false 를 내고 이미 있는 (진격봇, 4213)으로 INSERT: 503 · 새 users 0행 · 감사 0행")
  void raceOnNicknameCode() {
    doReturn(false)
        .when(userProfileRepository)
        .existsByNicknameAndNicknameCode(anyString(), anyLong());
    doReturn(4213).when(nicknameRules).drawCode();
    long before = usersCount();

    HttpReply reply = create("진격봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(usersCount()).isEqualTo(before);
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 12 — UuidV7.next 가 A uid 를 냄: 503 · 새 행 0 · uid 사전 조회 0회")
  void raceOnUid() {
    doReturn(A).when(uuidV7).next(any());
    long before = usersCount();
    long profilesBefore =
        coreDb.sql("SELECT count(*) FROM user_profiles").query(Long.class).single();

    HttpReply reply = create("새봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(usersCount()).isEqualTo(before);
    assertThat(coreDb.sql("SELECT count(*) FROM user_profiles").query(Long.class).single())
        .isEqualTo(profilesBefore);
    verify(memberRepository, never()).findStateByUid(any());
    verify(systemAccountRepository, never()).findAuditRow(any());
    verify(systemAccountRepository, never()).insertProfile(any(), any(), any(), any());
  }

  @Test
  @DisplayName("케이스 13 — 닉네임에 NUL(\"a\\u0000b\"): 503 upstream-unavailable · 새 행 0")
  void nulCharacter() {
    long before = usersCount();

    HttpReply reply = create("a\u0000b");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(usersCount()).isEqualTo(before);
  }

  @Test
  @DisplayName("케이스 14 — user_profiles INSERT 가 터지면 503 · 새 users 0행(둘 다 되돌림) · 감사 0행")
  void profileFailureRollsBack() {
    doThrow(new DataAccessResourceFailureException("core DB 순단"))
        .when(systemAccountRepository)
        .insertProfile(any(), any(), any(), any());
    long before = usersCount();

    HttpReply reply = create("진격봇");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(usersCount()).isEqualTo(before);
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("케이스 15 — 만들기는 감독·core 를 부르지 않는다")
  void callsNothingOutside() {
    assertThat(create("진격봇").status()).isEqualTo(200);

    verifyNoInteractions(supervisor, coreTokenClient);
  }

  @Test
  @DisplayName(
      "케이스 16 — 감사 1행: bot_account.create · bot_account · 새 users.id · uid · admin-example · detail 닉네임·코드(문자열) 순서")
  void auditRow() {
    HttpReply reply = create("진격봇");
    assertThat(reply.status()).isEqualTo(200);

    assertThat(auditCount()).isEqualTo(1);
    Map<String, Object> row = lastAudit();
    assertThat(row.get("action")).isEqualTo(BotAccountAuditActions.CREATE);
    assertThat(row.get("target_type")).isEqualTo("bot_account");
    assertThat(row.get("target_id")).isEqualTo(userRow(reply.path("uid").asString()).get("id"));
    assertThat(row.get("target_label")).isEqualTo(reply.path("uid").asString());
    assertThat(row.get("actor_name")).isEqualTo(KYP);
    JsonNode detail = lastAuditDetail();
    assertThat(detail.propertyNames()).containsExactly("nickname", "nicknameCode");
    assertThat(detail.path("nickname").asString()).isEqualTo("진격봇");
    assertThat(detail.path("nicknameCode").isString()).isTrue();
    assertThat(detail.path("nicknameCode").asString())
        .isEqualTo(reply.path("nicknameCode").asString());
  }

  @Test
  @DisplayName("케이스 17 — 감사 쓰기가 터져도 만들기·지우기 둘 다 200 · 계정 행 커밋 유지 · 카운터 bot_account 1씩 · ERROR")
  void auditFailureKeepsAccount(CapturedOutput output) {
    doThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .when(adminAuditLogRepository)
        .save(any());
    listing();
    double before = failedCount();

    HttpReply created = create("진격봇");
    assertThat(created.status()).as(created.raw()).isEqualTo(200);
    assertThat(failedCount()).isEqualTo(before + 1);
    String uid = created.path("uid").asString();
    assertThat(userRow(uid).get("deleted_at")).isNull();

    HttpReply deleted = admin("DELETE", "/v1/cowatch-bot-accounts/" + uid, null);
    assertThat(deleted.status()).as(deleted.raw()).isEqualTo(200);
    assertThat(failedCount()).isEqualTo(before + 2);
    assertThat(userRow(uid).get("deleted_at")).isNotNull();

    assertThat(auditCount()).isZero();
    List<String> errors =
        output.getAll().lines().filter(line -> line.contains("감사 기록 실패")).toList();
    assertThat(errors).hasSize(2).allSatisfy(line -> assertThat(line).contains("ERROR"));
  }

  private double failedCount() {
    var counter =
        meterRegistry.find(AuditRecorder.FAILURE_METER).tag("target_type", "bot_account").counter();
    return counter == null ? 0 : counter.count();
  }
}
