package com.yris.core.noticesnackbar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 설문 공지 스낵바 {@code GET /v1/notice-snackbar} 통합 테스트(core-web #237) — V38 시드(꺼짐) · 켜짐 200 · 꺼짐·빈 문구·빈
 * 주소 204 · updatedAt = content_updated_at · 표 제약.
 *
 * <p>쓰기 주체가 어드민이라 값은 SQL로 바꾼다. 설정 한 행은 정리 대상이 아니라 바꾼 값을 스스로 시드 상태로 되돌린다. {@link
 * CurationIntegrationTest}를 빌려 쓰는 것은 {@code MainBannerIT}와 같은 이유(컨텍스트 캐시)다.
 */
@CurationIntegrationTest
class NoticeSnackbarIT {

  private static final String MESSAGE = "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!";
  private static final String URL = "https://forms.gle/example";

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @AfterEach
  void tearDown() {
    // V38 시드 상태(꺼짐 · 빈 문구 · 빈 주소)로 되돌린다.
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = false, message = '', url = '',"
            + " content_updated_at = now(), updated_at = now() WHERE id = 1");
  }

  @Test
  @DisplayName("V38을 막 적용한 상태는 꺼짐 · 빈 문구 · 빈 주소 한 행이라 204 · 본문 없음 · Cache-Control: no-store다")
  void seedIsOff() {
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM notice_snackbar_config WHERE id = 1 AND enabled = false"
                    + " AND message = '' AND url = ''",
                Long.class))
        .isEqualTo(1L);

    MvcTestResult result = get();

    assertThat(result).hasStatus(204);
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result.getResponse().getContentAsByteArray()).isEmpty();
  }

  @Test
  @DisplayName(
      "켜져 있고 문구·주소가 있으면 200 · {id, message, url, updatedAt}이고 updatedAt은 content_updated_at이다")
  void enabledReturnsNotice() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = true, message = ?, url = ?,"
            + " content_updated_at = '2026-11-16T12:00:00Z', updated_at = '2026-11-16T12:05:00Z'"
            + " WHERE id = 1",
        MESSAGE,
        URL);

    MvcTestResult result = get();

    assertThat(result).hasStatusOk();
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result)
        .bodyJson()
        .as("updatedAt은 켜기/끄기에도 바뀌는 updated_at이 아니라 content_updated_at이다")
        .isStrictlyEqualTo(
            "{\"id\": 1, \"message\": \""
                + MESSAGE
                + "\", \"url\": \""
                + URL
                + "\", \"updatedAt\": \"2026-11-16T12:00:00Z\"}");
  }

  @Test
  @DisplayName("updatedAt은 저장된 시각을 자르지 않고 ISO-8601 UTC로 낸다 — 닫힘 기억 키가 같은 초 안의 재저장도 가른다")
  void updatedAtKeepsStoredPrecision() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = true, message = ?, url = ?,"
            + " content_updated_at = '2026-11-16T21:00:00.123456+09:00' WHERE id = 1",
        MESSAGE,
        URL);

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.updatedAt")
        .isEqualTo("2026-11-16T12:00:00.123456Z");
  }

  @Test
  @DisplayName("꺼져 있으면 문구·주소가 있어도 204다")
  void disabledIsNoContent() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = false, message = ?, url = ? WHERE id = 1",
        MESSAGE,
        URL);

    assertThat(get()).hasStatus(204);
  }

  @Test
  @DisplayName("켜져 있어도 문구가 비어 있으면(공백만 든 값 포함) 204다")
  void emptyMessageIsNoContent() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = true, message = '', url = ? WHERE id = 1",
        URL);
    assertThat(get()).hasStatus(204);

    jdbcTemplate.update("UPDATE notice_snackbar_config SET message = '   ' WHERE id = 1");
    assertThat(get()).hasStatus(204);
  }

  @Test
  @DisplayName("켜져 있어도 주소가 비어 있으면(공백만 든 값 포함) 204다")
  void emptyUrlIsNoContent() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = true, message = ?, url = '' WHERE id = 1",
        MESSAGE);
    assertThat(get()).hasStatus(204);

    jdbcTemplate.update("UPDATE notice_snackbar_config SET url = '   ' WHERE id = 1");
    assertThat(get()).hasStatus(204);
  }

  @Test
  @DisplayName("인증 없이 열린다 — 무효 토큰이 딸려 와도 막히지 않는다")
  void openWithoutAuth() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET enabled = true, message = ?, url = ? WHERE id = 1",
        MESSAGE,
        URL);

    assertThat(
            mvc.get()
                .uri("/v1/notice-snackbar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
        .hasStatusOk();
  }

  @Test
  @DisplayName("설정 행은 테스트 정리(DatabaseCleaner)가 지우지 않는다 — 정리 뒤에도 500이 아니라 204다")
  void cleanerKeepsConfigRow() {
    databaseCleaner.clear();

    assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM notice_snackbar_config", Long.class))
        .isEqualTo(1L);
    assertThat(get()).hasStatus(204);
  }

  @Test
  @DisplayName("표는 id = 1 한 행만 받는다")
  void singleRowOnly() {
    assertThatThrownBy(
            () -> jdbcTemplate.update("INSERT INTO notice_snackbar_config (id) VALUES (2)"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("문구는 200자, 주소는 2048자까지 받고 넘으면 표가 거절한다")
  void lengthLimits() {
    jdbcTemplate.update(
        "UPDATE notice_snackbar_config SET message = ?, url = ? WHERE id = 1",
        "가".repeat(200),
        "https://e.x/" + "a".repeat(2048 - "https://e.x/".length()));

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "UPDATE notice_snackbar_config SET message = ? WHERE id = 1", "가".repeat(201)))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "UPDATE notice_snackbar_config SET url = ? WHERE id = 1",
                    "https://e.x/" + "a".repeat(2049 - "https://e.x/".length())))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private MvcTestResult get() {
    return mvc.get().uri("/v1/notice-snackbar").exchange();
  }
}
