package com.yris.core.seo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import com.yris.core.support.GuideIntegrationTestSupport;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * 검색엔진용 주소 목록 — 목차 {@code GET /v1/sitemap.xml}, 고정 화면 파일 {@code /v1/sitemaps/main.xml}, 작품 파일
 * {@code /v1/sitemaps/anime-{id}.xml}을 실제 작품 축과 게시본 저장소 위에서.
 *
 * <p>가이드 통합 테스트의 공통 배선을 그대로 쓴다. 부모가 시즌 2 × 회차 12짜리 작품 둘(frieren·konosuba)을 게시 상태로 심고, 게시 상한은
 * DynamoDB 작품 메타 아이템이 정한다(통산 N — S1E{k}=k · S2E{k}=12+k). 상한 실패 주입용 스파이도 부모에 있다 — 여기 따로 두면 컨텍스트가 하나
 * 더 떠 테스트 DB 연결 한도를 넘는다.
 *
 * <p>사이트 오리진은 공통 배선이 고정한 사용자 웹 주소({@link #WEB_BASE_URL})다.
 */
class SitemapIntegrationTest extends GuideIntegrationTestSupport {

  private static final String SITEMAP_NAMESPACE = "http://www.sitemaps.org/schemas/sitemap/0.9";

  @Test
  @DisplayName("목차는 로그인 없이 받고, UTF-8 XML에 한 시간 공개 캐시로 나간다")
  void indexServedAnonymouslyAsCacheableXml() {
    MvcTestResult result = get("/v1/sitemap.xml");

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getContentType()).isEqualTo("application/xml;charset=UTF-8");
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
        .isEqualTo("public, max-age=3600");
    assertThat(parse(result).getDocumentElement().getLocalName()).isEqualTo("sitemapindex");
  }

  @Test
  @DisplayName("목차는 고정 화면 파일과 게시 이력이 있는 작품 파일을 웹 주소로 가리킨다 — 게시 이력 없는 작품은 없다")
  void indexPointsToMainAndPublishedAnime() {
    views.putMeta(frieren, 14);

    List<String> locs = locs(get("/v1/sitemap.xml"));

    assertThat(locs).first().isEqualTo(WEB_BASE_URL + "/sitemaps/main.xml");
    assertThat(locs).contains(animeSitemap(frieren)).doesNotContain(animeSitemap(konosuba));
  }

  @Test
  @DisplayName("고정 화면 파일은 로그인 없이 받고, 고정 화면을 언어별로 싣는다")
  void mainSitemapListsFixedPages() {
    MvcTestResult result = get("/v1/sitemaps/main.xml");

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
        .isEqualTo("public, max-age=3600");
    assertThat(locs(result))
        .contains(
            WEB_BASE_URL + "/?lang=ko",
            WEB_BASE_URL + "/?lang=en",
            WEB_BASE_URL + "/policies/privacy-policy?lang=ko")
        .noneMatch(loc -> loc.contains("/guide/"));
  }

  @Test
  @DisplayName("작품 파일은 게시 상한까지의 공개 회차만 시즌을 넘어 싣는다 — 가려진 회차·상한 뒤 회차는 없다")
  void animeSitemapUpToTheCeiling() {
    views.putMeta(frieren, 14); // 시즌당 12화 축에서 (2, 2)
    setPublishStatus("episode", history.episodeId(frieren, 1, 5), "closed");

    MvcTestResult result = get("/v1/sitemaps/anime-" + frieren + ".xml");

    assertThat(result).hasStatusOk();
    List<String> locs = locs(result);
    assertThat(locs)
        .contains(
            guide(frieren, 1, 1, "ko"),
            guide(frieren, 1, 12, "en"),
            guide(frieren, 2, 2, "ko"),
            guide(frieren, 2, 2, "en"))
        .doesNotContain(
            guide(frieren, 1, 5, "ko"), guide(frieren, 1, 5, "en"), guide(frieren, 2, 3, "ko"));
    // 시즌 1의 11화(5화 제외) + 시즌 2의 2화, 언어 둘.
    assertThat(locs).hasSize((11 + 2) * 2).allMatch(loc -> loc.contains(guidePrefix(frieren)));
  }

  @Test
  @DisplayName("게시 이력이 없는 작품의 파일은 404다")
  void animeWithoutHistoryIsNotFound() {
    views.putMeta(frieren, 14);

    assertThat(get("/v1/sitemaps/anime-" + konosuba + ".xml")).hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  @DisplayName("한 작품의 게시 상한을 읽지 못하면 그 작품 파일만 오류로 나가고, 목차와 다른 작품 파일은 200이다")
  void failingAnimeFailsOnlyItsOwnFile() {
    views.putMeta(frieren, 14);
    views.putMeta(konosuba, 3);
    doReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()))
        .when(viewRepository)
        .findPublishedCeiling(frieren);

    assertThat(get("/v1/sitemaps/anime-" + frieren + ".xml")).hasStatus5xxServerError();

    MvcTestResult index = get("/v1/sitemap.xml");
    assertThat(index).hasStatusOk();
    assertThat(locs(index)).contains(animeSitemap(frieren), animeSitemap(konosuba));

    MvcTestResult konosubaFile = get("/v1/sitemaps/anime-" + konosuba + ".xml");
    assertThat(konosubaFile).hasStatusOk();
    assertThat(locs(konosubaFile))
        .containsExactly(
            guide(konosuba, 1, 1, "ko"),
            guide(konosuba, 1, 1, "en"),
            guide(konosuba, 1, 2, "ko"),
            guide(konosuba, 1, 2, "en"),
            guide(konosuba, 1, 3, "ko"),
            guide(konosuba, 1, 3, "en"));
  }

  @Test
  @DisplayName("게시 시각이 있는 회차·언어에는 수정일을 달고, 목차의 작품 파일에도 그 작품의 가장 늦은 게시 시각을 단다")
  void lastModifiedFromPublication() {
    views.putMeta(frieren, 2);
    jdbcTemplate.update(
        "insert into guide_publication (anime_id, boundary_n, lang, published_at)"
            + " values (?, 2, 'ko', '2026-11-02T09:30:00Z'::timestamptz)",
        frieren);

    Document file = parse(get("/v1/sitemaps/anime-" + frieren + ".xml"));
    assertThat(lastModifiedOf(file, guide(frieren, 1, 2, "ko"))).isEqualTo("2026-11-02T09:30:00Z");
    assertThat(lastModifiedOf(file, guide(frieren, 1, 2, "en"))).isNull();
    assertThat(lastModifiedOf(file, guide(frieren, 1, 1, "ko"))).isNull();

    Document index = parse(get("/v1/sitemap.xml"));
    assertThat(lastModifiedOf(index, animeSitemap(frieren))).isEqualTo("2026-11-02T09:30:00Z");
  }

  /** {@code <loc>}이 그 주소인 항목의 {@code <lastmod>} — 없으면 null. */
  private static String lastModifiedOf(Document document, String loc) {
    NodeList locs = document.getElementsByTagNameNS(SITEMAP_NAMESPACE, "loc");
    for (int index = 0; index < locs.getLength(); index++) {
      if (loc.equals(locs.item(index).getTextContent())) {
        NodeList lastmods =
            ((org.w3c.dom.Element) locs.item(index).getParentNode())
                .getElementsByTagNameNS(SITEMAP_NAMESPACE, "lastmod");
        return lastmods.getLength() == 0 ? null : lastmods.item(0).getTextContent();
      }
    }
    throw new AssertionError("sitemap에 그 주소가 없습니다: " + loc);
  }

  private MvcTestResult get(String path) {
    return mvc.get().uri(path).exchange();
  }

  private static String animeSitemap(long animeId) {
    return WEB_BASE_URL + "/sitemaps/anime-" + animeId + ".xml";
  }

  private static String guidePrefix(long animeId) {
    return "/anime/" + animeId + "/guide/";
  }

  private static String guide(long animeId, int season, int episode, String lang) {
    return "%s/anime/%d/guide/%d/%d?lang=%s"
        .formatted(WEB_BASE_URL, animeId, season, episode, lang);
  }

  /** {@code <loc>} 값을 문서 순서대로 — 목차든 주소 목록이든 같은 이름공간의 같은 요소다. */
  private List<String> locs(MvcTestResult result) {
    NodeList nodes = parse(result).getElementsByTagNameNS(SITEMAP_NAMESPACE, "loc");
    List<String> locs = new ArrayList<>();
    for (int index = 0; index < nodes.getLength(); index++) {
      locs.add(nodes.item(index).getTextContent());
    }
    return locs;
  }

  /** 응답을 네임스페이스를 아는 파서로 되읽는다. */
  private Document parse(MvcTestResult result) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      return factory.newDocumentBuilder().parse(new InputSource(new StringReader(bodyOf(result))));
    } catch (ParserConfigurationException | SAXException | IOException unparsable) {
      throw new IllegalStateException("sitemap 응답을 XML로 읽지 못했습니다", unparsable);
    }
  }
}
