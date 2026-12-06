package com.yris.core.banner;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이벤트 목록 {@code GET /v1/event-list} 통합 테스트(core-web #179) — 순서 · 사진 배너만 · 게시 기간 무관 · 언어권 문구 · 빈 문구
 * null · hasNew · 배너 삭제 CASCADE.
 *
 * <p>쓰기 주체가 어드민이라 픽스처는 SQL로 넣는다. {@link CurationIntegrationTest}를 빌려 쓰는 것은 {@code MainBannerIT}와 같은
 * 이유(컨텍스트 캐시 — 자산 base 포함 같은 설정)다.
 */
@CurationIntegrationTest
class EventListIT {

  /** 한국어권 — ko 태그가 뒤에(q 낮게) 있어도 한국어권이다. */
  private static final String KO = "en-US,ko;q=0.8";

  private static final String EN = "en-US";

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @AfterEach
  void tearDown() {
    databaseCleaner.clear();
  }

  @Test
  @DisplayName("카드는 position 오름차순이고, PC·모바일 사진을 둘 다 자산 base를 붙인 절대 URL로 내린다")
  void orderAndImageUrls() {
    long first = insertImage("NULL");
    long second = insertImage("NULL");
    long third = insertImage("NULL");
    addItem(third, 3, false);
    addItem(first, 1, false);
    addItem(second, 2, false);

    MvcTestResult result = get(KO).exchange();

    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[*].bannerId")
        .asArray()
        .containsExactly((int) first, (int) second, (int) third);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].imagePcUrl")
        .isEqualTo("https://cdn.test.example/main-banner/" + first + "/pc.webp");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].imageMobileUrl")
        .isEqualTo("https://cdn.test.example/main-banner/" + first + "/mobile.webp");
    assertThat(result).bodyJson().extractingPath("$.items[0].linkUrl").isEqualTo("/event/" + first);
  }

  @Test
  @DisplayName("사진 배너만 나온다 — 1위 방 행이 들어 있어도 버린다")
  void onlyImageBanners() {
    long cowatchTop = cowatchTopId();
    long image = insertImage("NULL");
    addItem(cowatchTop, 1, true);
    addItem(image, 2, false);

    MvcTestResult result = get(KO).exchange();

    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[*].bannerId")
        .asArray()
        .containsExactly((int) image);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.hasNew")
        .as("버린 행의 NEW는 세지 않는다")
        .isEqualTo(false);
  }

  @Test
  @DisplayName("배너 게시 기간은 보지 않는다 — 종료된 배너·시작 전 배너도 카드로 나온다")
  void ignoresBannerPeriod() {
    long ended = insertImage("now() - interval '1 hour'");
    long upcoming =
        insertImageWithPeriod("now() + interval '1 hour'", "now() + interval '2 hours'");
    addItem(ended, 1, false);
    addItem(upcoming, 2, false);

    assertThat(get(KO))
        .bodyJson()
        .extractingPath("$.items[*].bannerId")
        .asArray()
        .containsExactly((int) ended, (int) upcoming);
  }

  @Test
  @DisplayName("한 배너가 언어권마다 자기 문구로 나온다 — 언어권은 Accept-Language로 정한다")
  void textByAcceptLanguage() {
    long banner = insertImage("NULL");
    jdbcTemplate.update(
        "UPDATE main_banner SET title_ko = '한국어 제목', description_ko = '한국어 설명',"
            + " cta_label_ko = '보러 가기', title_en = 'English title',"
            + " description_en = 'English description', cta_label_en = 'Watch' WHERE id = ?",
        banner);
    addItem(banner, 1, false);

    assertThat(get(KO))
        .as("ko 태그가 뒤에 있어도 한국어권")
        .bodyJson()
        .isLenientlyEqualTo(
            "{\"items\": [{\"title\": \"한국어 제목\", \"description\": \"한국어 설명\","
                + " \"ctaLabel\": \"보러 가기\"}]}");
    assertThat(get(EN))
        .bodyJson()
        .isLenientlyEqualTo(
            "{\"items\": [{\"title\": \"English title\", \"description\": \"English description\","
                + " \"ctaLabel\": \"Watch\"}]}");
    assertThat(mvc.get().uri("/v1/event-list"))
        .as("헤더가 없으면 영어권")
        .bodyJson()
        .extractingPath("$.items[0].title")
        .isEqualTo("English title");
  }

  @Test
  @DisplayName("그 언어권 문구가 비어 있으면(NULL·빈 문자열·공백) title·description·ctaLabel이 null이다")
  void missingTextIsNull() {
    long banner = insertImage("NULL");
    jdbcTemplate.update(
        "UPDATE main_banner SET title_ko = '한국어 제목', description_ko = '설명', cta_label_ko = 'CTA',"
            + " title_en = NULL, description_en = '', cta_label_en = '   ' WHERE id = ?",
        banner);
    addItem(banner, 1, false);

    assertThat(get(EN))
        .bodyJson()
        .isLenientlyEqualTo(
            "{\"items\": [{\"bannerId\": "
                + banner
                + ", \"title\": null, \"description\": null, \"ctaLabel\": null}]}");
  }

  @Test
  @DisplayName("hasNew — NEW가 켜진 카드가 하나라도 있으면 참, 없으면 거짓이다")
  void hasNew() {
    long plain = insertImage("NULL");
    long fresh = insertImage("NULL");
    addItem(plain, 1, false);
    addItem(fresh, 2, false);

    MvcTestResult allOff = get(KO).exchange();
    assertThat(allOff).bodyJson().extractingPath("$.hasNew").isEqualTo(false);
    assertThat(allOff)
        .bodyJson()
        .extractingPath("$.items[*].isNew")
        .asArray()
        .containsExactly(false, false);

    jdbcTemplate.update("UPDATE event_list_item SET is_new = true WHERE banner_id = ?", fresh);

    MvcTestResult oneOn = get(KO).exchange();
    assertThat(oneOn).bodyJson().extractingPath("$.hasNew").isEqualTo(true);
    assertThat(oneOn)
        .bodyJson()
        .extractingPath("$.items[*].isNew")
        .asArray()
        .containsExactly(false, true);
  }

  @Test
  @DisplayName("목록이 비면 hasNew false·items []이고, 캐시 헤더는 no-store · Vary: Accept-Language다")
  void emptyListAndHeaders() {
    MvcTestResult result = get(KO).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result.getResponse().getHeaders(HttpHeaders.VARY))
        .contains(HttpHeaders.ACCEPT_LANGUAGE);
    assertThat(result).bodyJson().isStrictlyEqualTo("{\"hasNew\": false, \"items\": []}");
  }

  @Test
  @DisplayName("배너를 지우면 카드도 함께 사라진다(ON DELETE CASCADE)")
  void deletingBannerRemovesItem() {
    long kept = insertImage("NULL");
    long removed = insertImage("NULL");
    addItem(kept, 1, false);
    addItem(removed, 2, true);

    jdbcTemplate.update("DELETE FROM main_banner WHERE id = ?", removed);

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_list_item WHERE banner_id = ?", Long.class, removed))
        .isZero();
    MvcTestResult result = get(KO).exchange();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[*].bannerId")
        .asArray()
        .containsExactly((int) kept);
    assertThat(result).bodyJson().extractingPath("$.hasNew").isEqualTo(false);
  }

  private MockMvcTester.MockMvcRequestBuilder get(String acceptLanguage) {
    return mvc.get().uri("/v1/event-list").header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
  }

  /** 지금 시작한 사진 배너 한 행(문구 없음). 종료는 SQL 식으로 받는다. */
  private long insertImage(String endsAtSql) {
    return insertImageWithPeriod("now() - interval '2 hours'", endsAtSql);
  }

  /** 사진 배너 한 행(문구 없음). 시각은 SQL 식으로 받는다. 사진 키·링크는 id를 넣어야 해서 넣은 뒤 채운다. */
  private long insertImageWithPeriod(String startsAtSql, String endsAtSql) {
    Long id =
        jdbcTemplate.queryForObject(
            "INSERT INTO main_banner"
                + " (kind, image_pc_asset_key, image_mobile_asset_key, link_url, starts_at, ends_at)"
                + " VALUES ('IMAGE', 'pending', 'pending', 'pending', "
                + startsAtSql
                + ", "
                + endsAtSql
                + ") RETURNING id",
            Long.class);
    jdbcTemplate.update(
        "UPDATE main_banner SET image_pc_asset_key = ?, image_mobile_asset_key = ?, link_url = ?"
            + " WHERE id = ?",
        "main-banner/" + id + "/pc.webp",
        "main-banner/" + id + "/mobile.webp",
        "/event/" + id,
        id);
    return id;
  }

  /** 1위 방 행 — 시드가 정리로 지워졌으면 다시 넣는다(한 행만 허용). */
  private long cowatchTopId() {
    jdbcTemplate.update(
        "INSERT INTO main_banner (kind, starts_at) VALUES ('COWATCH_TOP', '2000-01-01Z')"
            + " ON CONFLICT DO NOTHING");
    return jdbcTemplate.queryForObject(
        "SELECT id FROM main_banner WHERE kind = 'COWATCH_TOP'", Long.class);
  }

  private void addItem(long bannerId, int position, boolean isNew) {
    jdbcTemplate.update(
        "INSERT INTO event_list_item (banner_id, position, is_new) VALUES (?, ?, ?)",
        bannerId,
        position,
        isNew);
  }
}
