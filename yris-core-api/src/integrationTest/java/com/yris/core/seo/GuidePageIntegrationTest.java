package com.yris.core.seo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.yris.core.support.GuideIntegrationTestSupport;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 가이드 페이지 첫 HTML {@code GET /v1/web-pages/anime/{id}/guide/{season}/{episode}} — 실제 작품 축과 게시본 저장소
 * 위에서.
 *
 * <p>앱 HTML 틀은 웹이 없으므로 공통 배선의 스파이로 준다. 부모가 시즌 2 × 회차 12짜리 작품 둘(frieren·konosuba)을 게시 상태로 심고, 블록 노출
 * 구성은 10종 전부다. 게시 상한은 DynamoDB 작품 메타 아이템이 정한다(통산 N).
 */
class GuidePageIntegrationTest extends GuideIntegrationTestSupport {

  private static final String TEMPLATE =
      "<!doctype html><html lang=\"ko\"><head><meta charset=\"UTF-8\"><title>Yris</title>"
          + "<meta name=\"description\" content=\"사이트 공통 설명\">"
          + "<script type=\"module\" src=\"/assets/index-abc.js\"></script></head>"
          + "<body><div id=\"root\"></div></body></html>";

  private static final String SUMMARY_PAYLOAD =
      """
      {"view":{"epNum":1,"epTitle":"모험의 끝","synopsisText":"용사 일행이 마왕을 쓰러뜨렸다.",
        "summaryBase":[{"title":"귀환","description":"왕도로 돌아온다."}]}}
      """;

  @BeforeEach
  void stubTemplate() {
    doReturn(TEMPLATE).when(webPageTemplate).html();
  }

  @Test
  @DisplayName("로그인 없이 받고, UTF-8 HTML에 CloudFront 한 시간 캐시로 나가며 본문에 그 회차 블록 글이 있다")
  void servesGuideHtml() {
    views.putMeta(frieren, 14);
    views.putBlock(frieren, "ko", 1, "episode-summary", SUMMARY_PAYLOAD);

    MvcTestResult result = get("/v1/web-pages/anime/" + frieren + "/guide/1/1?lang=ko");

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getContentType()).isEqualTo("text/html;charset=UTF-8");
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
        .isEqualTo("public, max-age=0, s-maxage=3600");
    Document document = Jsoup.parse(bodyOf(result));
    assertThat(document.title()).endsWith("1화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
    assertThat(document.selectFirst("link[rel=canonical]").attr("href"))
        .isEqualTo(WEB_BASE_URL + "/anime/" + frieren + "/guide/1/1?lang=ko");
    assertThat(document.selectFirst("#root > main[data-yris-ssr] section#episode-summary").text())
        .contains("모험의 끝", "용사 일행이 마왕을 쓰러뜨렸다.", "귀환", "왕도로 돌아온다.");
    assertThat(document.select("script[type=module]")).hasSize(1);
  }

  @Test
  @DisplayName("주소에 lang이 없으면 한국어로 그리고 대표 주소에 쿼리를 달지 않는다")
  void koreanWithoutLanguageInAddress() {
    views.putMeta(frieren, 14);
    views.putBlock(frieren, "ko", 1, "episode-summary", SUMMARY_PAYLOAD);

    Document document = Jsoup.parse(bodyOf(get("/v1/web-pages/anime/" + frieren + "/guide/1/1")));

    assertThat(document.selectFirst("html").attr("lang")).isEqualTo("ko");
    assertThat(document.title()).endsWith("1화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
    assertThat(document.selectFirst("link[rel=canonical]").attr("href"))
        .isEqualTo(WEB_BASE_URL + "/anime/" + frieren + "/guide/1/1");
    assertThat(document.selectFirst("section#episode-summary").text()).contains("모험의 끝");
  }

  /** SPEC-FDH-371-api 케이스 21 — 표시 번호 표가 실제 회차 목록 조회에서 오고, 주소는 시즌 안 번호 그대로다. */
  @Test
  @DisplayName("시즌 2 시작 번호가 0이면 S2E1 제목은 「시즌 2 0화」, 대표 주소·다음 회차 링크는 시즌 안 번호다")
  void episodeLabelsUseDisplayNumber() {
    jdbcTemplate.update(
        "update season set display_start_number = 0 where anime_id = ? and season_number = 2",
        frieren);
    views.putMeta(frieren, 14);
    views.putBlock(frieren, "ko", 13, "episode-summary", SUMMARY_PAYLOAD);

    Document document =
        Jsoup.parse(bodyOf(get("/v1/web-pages/anime/" + frieren + "/guide/2/1?lang=ko")));

    assertThat(document.title()).endsWith("시즌 2 0화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
    assertThat(document.selectFirst("link[rel=canonical]").attr("href"))
        .isEqualTo(WEB_BASE_URL + "/anime/" + frieren + "/guide/2/1?lang=ko");
    assertThat(document.select("main nav a").eachText()).contains("다음 회차: 시즌 2 1화");
    assertThat(document.select("main nav a").eachAttr("href"))
        .contains("/anime/" + frieren + "/guide/2/2?lang=ko");
  }

  @Test
  @DisplayName("게시 상한 너머 회차는 본문 없이 검색 제외 표시만 단다")
  void notYetPublishedIsNoindex() {
    views.putMeta(frieren, 1);

    MvcTestResult result = get("/v1/web-pages/anime/" + frieren + "/guide/1/2?lang=ko");

    assertThat(result).hasStatusOk();
    Document document = Jsoup.parse(bodyOf(result));
    assertThat(document.selectFirst("meta[name=robots]").attr("content")).isEqualTo("noindex");
    assertThat(document.select("link[rel=canonical], section")).isEmpty();
  }

  @Test
  @DisplayName("없는 작품과 번호가 아닌 주소는 404다 — CloudFront가 앱의 없는 화면으로 바꾼다")
  void notFound() {
    assertThat(get("/v1/web-pages/anime/999999/guide/1/1")).hasStatus(HttpStatus.NOT_FOUND);
    assertThat(get("/v1/web-pages/anime/abc/guide/1/1")).hasStatus(HttpStatus.NOT_FOUND);
    assertThat(get("/v1/web-pages/anime/" + frieren + "/guide/0/1"))
        .hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  @DisplayName("앱 틀을 읽지 못하면 5xx다 — CloudFront가 S3의 앱 HTML로 넘긴다")
  void templateFailureIsServerError() {
    views.putMeta(frieren, 14);
    views.putBlock(frieren, "ko", 1, "episode-summary", SUMMARY_PAYLOAD);
    doThrow(new IllegalStateException("틀 없음")).when(webPageTemplate).html();

    assertThat(get("/v1/web-pages/anime/" + frieren + "/guide/1/1?lang=ko"))
        .hasStatus5xxServerError();
  }

  private MvcTestResult get(String path) {
    return mvc.get().uri(path).exchange();
  }
}
