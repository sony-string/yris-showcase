package com.yris.core.seo.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.Language;
import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeLinkResult;
import com.yris.core.guide.dto.interdomain.result.EpisodePointResult;
import com.yris.core.guide.dto.interdomain.result.GuideAnimeResult;
import com.yris.core.guide.dto.interdomain.result.GuideBlockResult;
import com.yris.core.guide.dto.interdomain.result.GuideEpisodeResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewResult;
import com.yris.core.seo.dto.interdomain.query.GuidePageQuery;
import java.util.List;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가이드 페이지 첫 HTML — 머리 정보(제목·설명·대표 주소·언어판·공유 미리보기·구조화 데이터), 본문, 준비 안 된 회차.
 *
 * <p>틀은 웹 {@code index.html}을 줄인 모양이다 — 사이트 공통 제목·설명·공유 미리보기와 앱 번들 스크립트, 빈 앱 자리.
 */
class GuidePageDocumentTest {

  private static final String ORIGIN = "https://yris.live";
  private static final long FRIEREN = 6L;

  private static final String TEMPLATE =
      """
      <!doctype html>
      <html lang="ko">
        <head>
          <meta charset="UTF-8" />
          <title>Yris(이리스) — 스포일러 없는 애니메이션 가이드</title>
          <meta name="description" content="사이트 공통 설명" />
          <meta property="og:type" content="website" />
          <meta property="og:title" content="사이트 공통 제목" />
          <meta name="twitter:card" content="summary_large_image" />
          <script type="module" crossorigin src="/assets/index-abc123.js"></script>
        </head>
        <body>
          <div id="root"></div>
        </body>
      </html>
      """;

  private static final String SUMMARY_VIEW =
      """
      {"epNum":3,"epTitle":"창공의 마법","synopsisText":"프리렌 일행이 **북쪽**으로 간다.",
       "summaryBase":[{"title":"여정","description":"페른이 합류한다."}]}
      """;

  private final ObjectMapper objectMapper = JsonMapper.builder().build();

  @Nested
  @DisplayName("머리")
  class Head {

    @Test
    @DisplayName("제목·설명은 웹과 같은 형식이고 문서 언어는 그 언어다")
    void titleAndDescription() {
      Document document = render(Language.KO, true, ready());

      assertThat(document.title()).isEqualTo("장송의 프리렌 3화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
      assertThat(document.select("meta[name=description]"))
          .singleElement()
          .extracting(meta -> meta.attr("content"))
          .isEqualTo("장송의 프리렌 3화까지 본 사람을 위한 인물·줄거리 정리예요. 다음 화 스포일러 없이 지금까지의 흐름만 담았어요.");
      assertThat(document.selectFirst("html").attr("lang")).isEqualTo("ko");
    }

    @Test
    @DisplayName("대표 주소와 언어판 주소에 웹이 다시 다는 표시를 붙인다 — 주소의 lang만 남긴다")
    void canonicalAndAlternatesCarryHeadMarker() {
      Document document = render(Language.KO, true, ready());

      String page = ORIGIN + "/anime/6/guide/1/3";
      assertThat(document.select("link[rel=canonical][data-yris-head]"))
          .singleElement()
          .extracting(link -> link.attr("href"))
          .isEqualTo(page + "?lang=ko");
      assertThat(document.select("link[rel=alternate][data-yris-head]"))
          .extracting(link -> link.attr("hreflang") + "=" + link.attr("href"))
          .containsExactly(
              "ko=" + page + "?lang=ko", "en=" + page + "?lang=en", "x-default=" + page);
    }

    @Test
    @DisplayName("영어로 그리면 영어 제목·문서 언어이고, 주소에 lang이 없으면 대표 주소에 쿼리를 달지 않는다")
    void englishWithoutLanguageInAddress() {
      GuideViewResult guide =
          new GuideViewResult(
              new GuideAnimeResult(FRIEREN, "Frieren: Beyond Journey's End", null, 28, null),
              episode(),
              new EpisodePointResult(1, 10),
              List.of(new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));

      Document document = render(Language.EN, false, guide);

      assertThat(document.title())
          .isEqualTo(
              "Frieren: Beyond Journey's End Episode 3 Recap & Characters (Spoiler-Free) | Yris");
      assertThat(document.selectFirst("link[rel=canonical]").attr("href"))
          .isEqualTo(ORIGIN + "/anime/6/guide/1/3");
      assertThat(document.selectFirst("html").attr("lang")).isEqualTo("en");
    }

    @Test
    @DisplayName("공유 미리보기는 틀의 사이트 공통 값을 지우고 이 회차 값과 작품 커버로 단다")
    void openGraphReplacesSiteDefaults() {
      Document document = render(Language.KO, true, ready());

      assertThat(document.select("meta[property=og:type]"))
          .singleElement()
          .extracting(meta -> meta.attr("content"))
          .isEqualTo("article");
      assertThat(content(document, "og:title"))
          .isEqualTo("장송의 프리렌 3화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
      assertThat(content(document, "og:url")).isEqualTo(ORIGIN + "/anime/6/guide/1/3?lang=ko");
      assertThat(content(document, "og:image")).isEqualTo("https://asset.yris.live/frieren.jpg");
      assertThat(content(document, "og:locale")).isEqualTo("ko_KR");
      assertThat(document.select("meta[name=twitter:card]")).hasSize(1);
    }

    @Test
    @DisplayName("작품 커버가 없으면 사이트 기본 이미지를 쓴다")
    void defaultImageWithoutCover() {
      GuideViewResult guide =
          new GuideViewResult(
              new GuideAnimeResult(FRIEREN, "장송의 프리렌", null, 28, null),
              episode(),
              new EpisodePointResult(1, 10),
              List.of(new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));

      Document document = render(Language.KO, true, guide);

      assertThat(content(document, "og:image")).isEqualTo(ORIGIN + "/og-image.jpg");
      assertThat(content(document, "og:image:width")).isEqualTo("1200");
    }

    @Test
    @DisplayName("구조화 데이터는 경로 표시와 글 정보이고, 글 안의 </는 스크립트를 끝내지 않는다")
    void structuredData() {
      GuideViewResult guide =
          new GuideViewResult(
              new GuideAnimeResult(FRIEREN, "프리렌</script><b>", null, 28, null),
              episode(),
              new EpisodePointResult(1, 10),
              List.of(new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));

      String html =
          new GuidePageDocument(
                  query(Language.KO, true),
                  guide,
                  EpisodeDisplayNumbersResult.empty(),
                  ORIGIN,
                  objectMapper)
              .render(TEMPLATE);

      Element script = Jsoup.parse(html).selectFirst("script[type=application/ld+json]");
      assertThat(script.data()).doesNotContain("</script>").contains("<\\/script>");
      JsonNode graph = objectMapper.readTree(script.data()).path("@graph");
      assertThat(graph.get(0).path("@type").stringValue()).isEqualTo("BreadcrumbList");
      assertThat(graph.get(0).path("itemListElement")).hasSize(3);
      assertThat(graph.get(0).path("itemListElement").get(2).path("name").stringValue())
          .isEqualTo("프리렌</script><b> 3화");
      assertThat(graph.get(1).path("@type").stringValue()).isEqualTo("Article");
      assertThat(graph.get(1).path("inLanguage").stringValue()).isEqualTo("ko");
    }

    @Test
    @DisplayName("틀의 앱 번들 스크립트는 그대로 남는다")
    void keepsAppBundle() {
      Document document = render(Language.KO, true, ready());

      assertThat(document.select("script[type=module]"))
          .singleElement()
          .extracting(script -> script.attr("src"))
          .isEqualTo("/assets/index-abc123.js");
    }
  }

  @Nested
  @DisplayName("본문")
  class Body {

    @Test
    @DisplayName("앱 자리 안에 표시를 단 본문으로 제목·설명·블록 이름과 글을 넣는다")
    void blocksInsideRoot() {
      Element main = render(Language.KO, true, ready()).selectFirst("#root > main[data-yris-ssr]");

      assertThat(main.selectFirst("article > h1").text()).isEqualTo("장송의 프리렌 3화 요약·등장인물 (스포일러 없음)");
      Element section = main.selectFirst("section#episode-summary");
      assertThat(section.selectFirst("h2").text()).isEqualTo("회차별 요약");
      assertThat(section.text()).contains("창공의 마법", "페른이 합류한다.");
      assertThat(section.select("strong").eachText()).contains("북쪽");
    }

    @Test
    @DisplayName("이전·다음 회차와 작품 목록 링크는 주소의 lang을 잇고, 회차 제목은 쓰지 않는다")
    void navigationLinks() {
      Element nav = render(Language.KO, true, ready()).selectFirst("article > nav");

      assertThat(nav.select("a"))
          .extracting(link -> link.attr("href") + " " + link.text())
          .containsExactly(
              "/anime/6/guide/1/2?lang=ko 이전 회차: 2화",
              "/anime/6/guide/1/4?lang=ko 다음 회차: 4화",
              "/anime?lang=ko 작품 목록");
      assertThat(nav.text()).doesNotContain("다음 화 제목");
    }

    @Test
    @DisplayName("출처는 웹 푸터와 같은 문장과 링크다")
    void sources() {
      Element footer = render(Language.KO, true, ready()).selectFirst("article > footer");

      assertThat(footer.text())
          .isEqualTo("가이드 일부는 Fandom과 위키백과 문서를 바탕으로 작성했으며, 그 부분은 CC BY-SA 라이선스를 따릅니다.");
      assertThat(footer.select("a").eachAttr("href"))
          .containsExactly(
              "https://www.fandom.com",
              "https://ko.wikipedia.org",
              "https://creativecommons.org/licenses/by-sa/4.0/deed.ko");
    }

    @Test
    @DisplayName("view가 깨진 블록은 빼고 나머지를 그린다")
    void skipsUnreadableBlock() {
      GuideViewResult guide =
          new GuideViewResult(
              anime(),
              episode(),
              new EpisodePointResult(1, 10),
              List.of(
                  new GuideBlockResult("world-memo", "{not json", null),
                  new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));

      Document document = render(Language.KO, true, guide);

      assertThat(document.select("section").eachAttr("id")).containsExactly("episode-summary");
    }

    @Test
    @DisplayName("옮길 글이 없는 블록은 제목만 남기지 않고 구역째 뺀다")
    void skipsEmptyBlock() {
      GuideViewResult guide =
          new GuideViewResult(
              anime(),
              episode(),
              new EpisodePointResult(1, 10),
              List.of(
                  new GuideBlockResult("ability-table", "{\"rows\":[]}", null),
                  new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));

      Document document = render(Language.KO, true, guide);

      assertThat(document.select("section").eachAttr("id")).containsExactly("episode-summary");
    }
  }

  @Nested
  @DisplayName("준비 안 된 회차")
  class NotReady {

    @Test
    @DisplayName("본문 없이 검색 제외 표시만 달고 대표 주소·언어판·구조화 데이터를 달지 않는다")
    void noindexWithoutBody() {
      GuideViewResult guide =
          new GuideViewResult(anime(), episode(), new EpisodePointResult(1, 2), List.of());

      Document document = render(Language.KO, true, guide);

      assertThat(document.select("meta[name=robots][data-yris-head]"))
          .singleElement()
          .extracting(meta -> meta.attr("content"))
          .isEqualTo("noindex");
      assertThat(document.select("link[rel=canonical], link[rel=alternate]")).isEmpty();
      assertThat(document.select("script[type=application/ld+json]")).isEmpty();
      assertThat(document.getElementById("root").children()).isEmpty();
      assertThat(document.title()).isEqualTo("장송의 프리렌 3화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
    }
  }

  @Nested
  @DisplayName("표시 번호")
  class DisplayNumber {

    /** SPEC-FDH-371-api 케이스 18 — 시즌 2 시작 번호 0: 회차 이름은 표시 번호, 주소는 시즌 안 번호. */
    @Test
    @DisplayName("시작 번호 0인 시즌 2 1화는 「시즌 2 0화」로 적고 주소는 /guide/2/1 그대로다")
    void labelsUseDisplayNumberWhileAddressesKeepEpisodeNumber() {
      GuideViewResult guide =
          new GuideViewResult(
              anime(),
              new GuideEpisodeResult(
                  2,
                  1,
                  "새 여행",
                  new EpisodeLinkResult(1, 12, null),
                  new EpisodeLinkResult(2, 2, null)),
              new EpisodePointResult(2, 2),
              List.of(new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));
      EpisodeDisplayNumbersResult numbers =
          new EpisodeDisplayNumbersResult(Map.of(1, Map.of(12, 12), 2, Map.of(1, 0, 2, 1)));

      Document document =
          Jsoup.parse(
              new GuidePageDocument(
                      new GuidePageQuery(FRIEREN, 2, 1, Language.KO, true),
                      guide,
                      numbers,
                      ORIGIN,
                      objectMapper)
                  .render(TEMPLATE));

      assertThat(document.title()).isEqualTo("장송의 프리렌 시즌 2 0화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
      assertThat(document.selectFirst("link[rel=canonical]").attr("href"))
          .isEqualTo(ORIGIN + "/anime/" + FRIEREN + "/guide/2/1?lang=ko");
      assertThat(document.select("main nav a").eachText())
          .startsWith("이전 회차: 12화", "다음 회차: 시즌 2 1화");
      assertThat(document.select("main nav a").eachAttr("href"))
          .startsWith(
              "/anime/" + FRIEREN + "/guide/1/12?lang=ko",
              "/anime/" + FRIEREN + "/guide/2/2?lang=ko");
    }

    /** 케이스 19 — 표에 없는 회차는 시즌 안 번호로 적는다(NFR-2). */
    @Test
    @DisplayName("표가 비어 있으면 시즌 안 번호로 적는다")
    void fallsBackToEpisodeNumber() {
      assertThat(render(Language.KO, true, ready()).title())
          .isEqualTo("장송의 프리렌 3화 요약·등장인물 (스포일러 없음) | Yris(이리스)");
    }
  }

  private Document render(Language language, boolean inAddress, GuideViewResult guide) {
    return Jsoup.parse(
        new GuidePageDocument(
                query(language, inAddress),
                guide,
                EpisodeDisplayNumbersResult.empty(),
                ORIGIN,
                objectMapper)
            .render(TEMPLATE));
  }

  private static GuidePageQuery query(Language language, boolean inAddress) {
    return new GuidePageQuery(FRIEREN, 1, 3, language, inAddress);
  }

  private static GuideViewResult ready() {
    return new GuideViewResult(
        anime(),
        episode(),
        new EpisodePointResult(1, 10),
        List.of(new GuideBlockResult("episode-summary", SUMMARY_VIEW, null)));
  }

  private static GuideAnimeResult anime() {
    return new GuideAnimeResult(
        FRIEREN, "장송의 프리렌", "https://asset.yris.live/frieren.jpg", 28, "fantasy");
  }

  /** 이전·다음 회차 제목은 일부러 채운다 — 첫 HTML에 실리지 않는지 본다. */
  private static GuideEpisodeResult episode() {
    return new GuideEpisodeResult(
        1,
        3,
        "창공의 마법",
        new EpisodeLinkResult(1, 2, "이전 화 제목"),
        new EpisodeLinkResult(1, 4, "다음 화 제목"));
  }

  private static String content(Document document, String property) {
    return document.selectFirst("meta[property=" + property + "]").attr("content");
  }
}
