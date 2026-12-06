package com.yris.admin.noticesnackbar;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 설문 공지 스낵바 admin-api(core-web #237 계약). 표는 형제 core-api 마이그레이션(V38)이 만든 것이다.
 *
 * <p>다른 통합 테스트의 정리가 core DB를 통째로 비워 마이그레이션이 심은 행이 사라질 수 있다 — 그래서 매 테스트 앞에서 그 행을 표 기본값(꺼짐·빈 문구·빈
 * 주소)으로 다시 심는다. 마이그레이션의 시드도 {@code INSERT … (id) VALUES (1)} 그대로라 같은 행이다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class NoticeSnackbarIT {

  private static final String PATH = "/v1/notice-snackbar";
  private static final String ENABLED_PATH = PATH + "/enabled";
  private static final String MESSAGE = "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!";
  private static final String URL = "https://forms.gle/example";
  private static final Instant PAST = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private MockMvcTester mvc;
  @Autowired private DatabaseCleaner adminCleaner;
  @Autowired private DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  private JdbcClient coreDb;

  @BeforeEach
  void seed() {
    coreDb = JdbcClient.create(coreDataSource);
    reset();
  }

  @AfterEach
  void reset() {
    coreDb.sql("DELETE FROM notice_snackbar_config").update();
    coreDb.sql("INSERT INTO notice_snackbar_config (id) VALUES (1)").update();
    adminCleaner.clear();
  }

  @Test
  @DisplayName("처음 조회 — 마이그레이션이 심은 행 그대로 꺼짐·빈 문구·빈 주소다")
  void readsSeededRow() {
    MvcTestResult get = get();

    assertThat(get).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(false);
    assertThat(get).bodyJson().extractingPath("$.message").isEqualTo("");
    assertThat(get).bodyJson().extractingPath("$.url").isEqualTo("");
    assertThat(get)
        .bodyJson()
        .extractingPath("$.contentUpdatedAt")
        .isEqualTo(iso(column("content_updated_at")));
    assertThat(get).bodyJson().extractingPath("$.updatedAt").isEqualTo(iso(column("updated_at")));
  }

  @Test
  @DisplayName("문구·주소 저장 — 앞뒤 공백을 걷어 적고 두 시각이 함께 움직인다, 응답과 다음 조회가 글자 단위로 같다, 감사가 남는다")
  void savesContent() {
    pastTimestamps();

    MvcTestResult put = save("  " + MESSAGE + "  ", " " + URL + "\n");

    assertThat(put).hasStatusOk().bodyJson().extractingPath("$.message").isEqualTo(MESSAGE);
    assertThat(put).bodyJson().extractingPath("$.url").isEqualTo(URL);
    assertThat(put).bodyJson().extractingPath("$.enabled").isEqualTo(false);
    assertThat(text(get())).isEqualTo(text(put));
    assertThat(
            coreDb
                .sql("SELECT message || '|' || url || '|' || enabled FROM notice_snackbar_config")
                .query(String.class)
                .single())
        .as("core-api GET /v1/notice-snackbar 의 원천")
        .isEqualTo(MESSAGE + "|" + URL + "|false");
    assertThat(column("content_updated_at")).isAfter(PAST).isEqualTo(column("updated_at"));
    assertThat(
            JdbcClient.create(adminDataSource)
                .sql(
                    "SELECT actor_name || ' ' || action || ' ' || target_label || ' '"
                        + " || (detail -> 'message' ->> 'from') || '→' || (detail -> 'message' ->> 'to')"
                        + " || ' ' || (detail -> 'url' ->> 'to')"
                        + " FROM admin_audit_log WHERE target_type = 'notice_snackbar_config'")
                .query(String.class)
                .list())
        .containsExactly(
            AdminSessionTestSupport.ACCOUNT_ID
                + " notice_snackbar.change 공지 스낵바 →"
                + MESSAGE
                + " "
                + URL);
  }

  @Test
  @DisplayName("같은 문구·주소로 다시 저장하면 contentUpdatedAt은 그대로, updatedAt만 움직인다 — 감사는 남지 않는다")
  void sameContentKeepsContentTimestamp() {
    assertThat(save(MESSAGE, URL)).hasStatusOk();
    pastTimestamps();
    adminCleaner.clear();

    assertThat(save(MESSAGE + " ", URL)).hasStatusOk();

    assertThat(column("content_updated_at")).isEqualTo(PAST);
    assertThat(column("updated_at")).isAfter(PAST);
    assertThat(auditCount()).isZero();
  }

  @Test
  @DisplayName("주소만 바꿔도 contentUpdatedAt이 움직인다 — 닫았던 사용자에게 다시 뜬다")
  void urlChangeMovesContentTimestamp() {
    assertThat(save(MESSAGE, URL)).hasStatusOk();
    pastTimestamps();

    assertThat(save(MESSAGE, "https://forms.gle/other")).hasStatusOk();

    assertThat(column("content_updated_at")).isAfter(PAST);
  }

  @Test
  @DisplayName("409 — 문구·주소가 비었는데 켜면 notice-snackbar-empty이고 행은 그대로다")
  void enablingEmptyIsConflict() {
    pastTimestamps();

    assertThat(enable(true))
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("notice-snackbar-empty");

    assertThat(
            coreDb.sql("SELECT enabled FROM notice_snackbar_config").query(Boolean.class).single())
        .isFalse();
    assertThat(column("updated_at")).isEqualTo(PAST);
  }

  @Test
  @DisplayName("켜기·끄기 — updatedAt만 움직이고 contentUpdatedAt은 그대로다, 문구·주소도 그대로다")
  void togglingKeepsContentTimestamp() {
    assertThat(save(MESSAGE, URL)).hasStatusOk();
    pastTimestamps();

    MvcTestResult on = enable(true);

    assertThat(on).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(true);
    assertThat(on).bodyJson().extractingPath("$.message").isEqualTo(MESSAGE);
    assertThat(on).bodyJson().extractingPath("$.contentUpdatedAt").isEqualTo(iso(PAST));
    assertThat(column("content_updated_at")).isEqualTo(PAST);
    assertThat(column("updated_at")).isAfter(PAST);
    assertThat(text(get())).isEqualTo(text(on));

    assertThat(enable(false)).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(false);
    assertThat(column("content_updated_at")).isEqualTo(PAST);
  }

  @Test
  @DisplayName("끄기는 문구·주소가 비어 있어도 200이다")
  void disablingEmptyIsAllowed() {
    assertThat(enable(false)).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(false);
  }

  @Test
  @DisplayName(
      "문구 200자는 표 검사(char_length)와 같은 잣대다 — 한글 200자·이모지 섞인 200자(UTF-16 300)는 저장되고 201자는 400이다")
  void messageCapMatchesTable() {
    String hangul = "가".repeat(200);
    assertThat(save(hangul, URL)).hasStatusOk();
    assertInvalid(save(hangul + "가", URL), "message");

    String emoji = "설😀".repeat(100);
    assertThat(save(emoji, URL))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.message")
        .isEqualTo(emoji);
    assertInvalid(save(emoji + "🎉", URL), "message");

    assertThat(
            coreDb
                .sql("SELECT char_length(message) || ':' || message FROM notice_snackbar_config")
                .query(String.class)
                .single())
        .isEqualTo("200:" + emoji);
  }

  @Test
  @DisplayName("400 — 형식 위반이면 invalid-request이고 field가 어긴 칸이다, 행은 그대로다")
  void rejectsInvalidBody() {
    assertThat(save(MESSAGE, URL)).hasStatusOk();
    pastTimestamps();

    assertInvalid(save("   ", URL), "message");
    assertInvalid(save(MESSAGE, "forms.gle/abc"), "url");
    assertInvalid(save(MESSAGE, "javascript:alert(1)"), "url");
    assertInvalid(put(PATH, "{\"url\":\"" + URL + "\"}"), "message");
    assertInvalid(put(ENABLED_PATH, "{\"enabled\":\"true\"}"), "enabled");

    assertThat(column("updated_at")).isEqualTo(PAST);
    assertThat(
            coreDb
                .sql("SELECT message || '|' || url FROM notice_snackbar_config")
                .query(String.class)
                .single())
        .isEqualTo(MESSAGE + "|" + URL);
  }

  @Test
  @DisplayName("세션이 없으면 조회·두 저장 모두 401 unauthenticated이고 쓰지 않는다")
  void requiresSession() {
    MvcTestResult get = mvc.get().uri(PATH).exchange();
    MvcTestResult save =
        mvc.put()
            .uri(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(MESSAGE, URL))
            .exchange();
    MvcTestResult enable =
        mvc.put()
            .uri(ENABLED_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}")
            .exchange();

    for (MvcTestResult result : List.of(get, save, enable)) {
      assertThat(result)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
    assertThat(
            coreDb.sql("SELECT message FROM notice_snackbar_config").query(String.class).single())
        .isEmpty();
  }

  private MvcTestResult get() {
    return mvc.get().uri(PATH).session(session()).exchange();
  }

  private MvcTestResult save(String message, String url) {
    return put(PATH, body(message, url));
  }

  private MvcTestResult enable(boolean enabled) {
    return put(ENABLED_PATH, "{\"enabled\":" + enabled + "}");
  }

  private MvcTestResult put(String path, String body) {
    return mvc.put()
        .uri(path)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static String body(String message, String url) {
    return "{\"message\":\"%s\",\"url\":\"%s\"}"
        .formatted(message.replace("\n", "\\n"), url.replace("\n", "\\n"));
  }

  private static void assertInvalid(MvcTestResult result, String field) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.field").isEqualTo(field);
  }

  /** 두 시각을 과거로 돌려 «움직였는가»를 실행 속도와 무관하게 본다. */
  private void pastTimestamps() {
    coreDb
        .sql("UPDATE notice_snackbar_config SET content_updated_at = :at, updated_at = :at")
        .param("at", OffsetDateTime.ofInstant(PAST, ZoneOffset.UTC))
        .update();
  }

  private Instant column(String name) {
    return coreDb
        .sql("SELECT " + name + " FROM notice_snackbar_config")
        .query(OffsetDateTime.class)
        .single()
        .toInstant();
  }

  private int auditCount() {
    return JdbcClient.create(adminDataSource)
        .sql("SELECT count(*) FROM admin_audit_log WHERE target_type = 'notice_snackbar_config'")
        .query(Integer.class)
        .single();
  }

  private static String text(MvcTestResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private static String iso(Instant instant) {
    return instant.toString();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }
}
