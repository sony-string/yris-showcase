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

/**
 * 메인 배너 {@code GET /v1/main-banners} 통합 테스트(SPEC-FDH-391 §7 케이스 1·2·11 · 언어권 문구 · 기기별 사진).
 *
 * <p>쓰기 주체가 어드민이라 픽스처는 SQL로 넣는다. 게시 기간은 DB {@code now()} 기준 상대 시각으로 넣는다 — 서버 시계와 같은 기계다.
 *
 * <p>{@link CurationIntegrationTest}를 빌려 쓰는 것은 컨텍스트 캐시 때문이다 — 같은 설정(자산 base 포함)이라 앱을 한 번 더 띄우지 않는다.
 */
@CurationIntegrationTest
class MainBannerIT {

  /** 한국어권 — ko 태그가 뒤에(q 낮게) 있어도 한국어권이다. */
  private static final String KO = "en-US,ko;q=0.8";

  private static final String EN = "en-US";

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @AfterEach
  void tearDown() {
    // 설정 행은 정리 대상이 아니다 — 바꾼 값은 여기서 되돌린다.
    jdbcTemplate.update("UPDATE main_banner_config SET spotlight_on = true WHERE id = 1");
    databaseCleaner.clear();
  }

  @Test
  @DisplayName("케이스 1 — 칸에서 게시 중인 배너만 내린다(시작 예정·종료됨 제외)")
  void onlyLiveBanners() {
    long live = insertImage("now() - interval '1 hour'", "NULL");
    long upcoming = insertImage("now() + interval '1 hour'", "NULL");
    long ended = insertImage("now() - interval '2 hours'", "now() - interval '1 hour'");
    place("ko", "mobile", live, 1);
    place("ko", "mobile", upcoming, 2);
    place("ko", "mobile", ended, 3);

    assertThat(get(KO, "mobile"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items[*].id")
        .asArray()
        .containsExactly((int) live);
  }

  @Test
  @DisplayName("케이스 2 — 같은 배너가 칸마다 자기 순서로 나오고 다른 칸에 새지 않는다")
  void slotsAreSeparate() {
    long a = insertImage("now() - interval '1 hour'", "NULL");
    long b = insertImage("now() - interval '1 hour'", "NULL");
    place("ko", "pc", a, 1);
    place("ko", "pc", b, 2);
    place("ko", "mobile", b, 1);
    place("ko", "mobile", a, 3);

    assertThat(get(KO, "pc"))
        .bodyJson()
        .extractingPath("$.items[*].id")
        .asArray()
        .containsExactly((int) a, (int) b);
    assertThat(get(KO, "mobile"))
        .bodyJson()
        .extractingPath("$.items[*].id")
        .asArray()
        .containsExactly((int) b, (int) a);
    assertThat(get(EN, "pc")).bodyJson().extractingPath("$.items").asArray().isEmpty();
  }

  @Test
  @DisplayName("1위 방 자리는 kind만, 사진 배너는 자산 base를 붙인 절대 URL로 나온다")
  void cowatchTopAndImageUrl() {
    long cowatchTop = cowatchTopId();
    long image = insertImage("now() - interval '1 hour'", "NULL");
    place("en", "pc", cowatchTop, 1);
    place("en", "pc", image, 2);

    var result = get(EN, "pc").exchange();

    assertThat(result).bodyJson().extractingPath("$.items[0].kind").isEqualTo("COWATCH_TOP");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[1].imageUrl")
        .isEqualTo("https://cdn.test.example/main-banner/" + image + "/pc.webp");
  }

  @Test
  @DisplayName("한 배너가 언어권마다 자기 문구로 나온다 — 언어권은 Accept-Language로 정한다")
  void textByAcceptLanguage() {
    long banner = insertImage("now() - interval '1 hour'", "NULL");
    jdbcTemplate.update(
        "UPDATE main_banner SET title_ko = '한국어 제목', cta_label_ko = '보러 가기',"
            + " title_en = 'English title', cta_label_en = 'Watch' WHERE id = ?",
        banner);
    place("ko", "pc", banner, 1);
    place("en", "pc", banner, 1);

    assertThat(get(KO, "pc"))
        .as("ko 태그가 뒤에 있어도 한국어권")
        .bodyJson()
        .extractingPath("$.items[0].title")
        .isEqualTo("한국어 제목");
    assertThat(get("en-US", "pc"))
        .bodyJson()
        .extractingPath("$.items[0].title")
        .isEqualTo("English title");
    assertThat(mvc.get().uri("/v1/main-banners").param("device", "pc"))
        .as("헤더가 없으면 영어권")
        .bodyJson()
        .extractingPath("$.items[0].ctaLabel")
        .isEqualTo("Watch");
  }

  @Test
  @DisplayName("기기가 mobile이면 모바일 사진 주소를 내린다")
  void mobileImage() {
    long banner = insertImage("now() - interval '1 hour'", "NULL");
    place("ko", "mobile", banner, 1);

    assertThat(get(KO, "mobile"))
        .bodyJson()
        .extractingPath("$.items[0].imageUrl")
        .isEqualTo("https://cdn.test.example/main-banner/" + banner + "/mobile.webp");
  }

  @Test
  @DisplayName("그 언어권 문구가 비어 있으면 title·description·ctaLabel이 null이다")
  void missingTextIsNull() {
    long banner = insertImage("now() - interval '1 hour'", "NULL");
    jdbcTemplate.update(
        "UPDATE main_banner SET title_ko = '한국어 제목', description_ko = '설명', cta_label_ko = 'CTA'"
            + " WHERE id = ?",
        banner);
    place("en", "pc", banner, 1);

    assertThat(get(EN, "pc"))
        .bodyJson()
        .isLenientlyEqualTo(
            "{\"items\": [{\"id\": "
                + banner
                + ", \"title\": null, \"description\": null, \"ctaLabel\": null}]}");
  }

  @Test
  @DisplayName("케이스 11 — 설정 행의 스위치를 끄면 다음 조회의 spotlightOn이 false다")
  void spotlightSwitch() {
    assertThat(get(KO, "pc"))
        .bodyJson()
        .extractingPath("$.spotlightOn")
        .as("V31 시드 — 첫 배포는 켬")
        .isEqualTo(true);

    jdbcTemplate.update("UPDATE main_banner_config SET spotlight_on = false WHERE id = 1");

    assertThat(get(KO, "pc")).bodyJson().extractingPath("$.spotlightOn").isEqualTo(false);
  }

  /** 칸 조회 — 언어권은 {@code Accept-Language}로 고른다. */
  private MockMvcTester.MockMvcRequestBuilder get(String acceptLanguage, String device) {
    return mvc.get()
        .uri("/v1/main-banners")
        .param("device", device)
        .header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
  }

  /** 사진 배너 한 행(문구 없음). 시각은 SQL 식으로 받는다. 사진 키는 id를 넣어야 해서 넣은 뒤 채운다. */
  private long insertImage(String startsAtSql, String endsAtSql) {
    Long id =
        jdbcTemplate.queryForObject(
            "INSERT INTO main_banner"
                + " (kind, image_pc_asset_key, image_mobile_asset_key, link_url, starts_at, ends_at)"
                + " VALUES ('IMAGE', 'pending', 'pending', '/anime/1/guide', "
                + startsAtSql
                + ", "
                + endsAtSql
                + ") RETURNING id",
            Long.class);
    jdbcTemplate.update(
        "UPDATE main_banner SET image_pc_asset_key = ?, image_mobile_asset_key = ? WHERE id = ?",
        "main-banner/" + id + "/pc.webp",
        "main-banner/" + id + "/mobile.webp",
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

  private void place(String lang, String device, long bannerId, int position) {
    jdbcTemplate.update(
        "INSERT INTO main_banner_placement (lang, device, banner_id, position) VALUES (?, ?, ?, ?)",
        lang,
        device,
        bannerId,
        position);
  }
}
