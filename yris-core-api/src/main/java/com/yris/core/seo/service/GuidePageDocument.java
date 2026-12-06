package com.yris.core.seo.service;

import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeLinkResult;
import com.yris.core.guide.dto.interdomain.result.GuideBlockResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewResult;
import com.yris.core.seo.dto.interdomain.query.GuidePageQuery;
import com.yris.core.seo.service.GuidePageText.SourcePiece;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import tools.jackson.databind.ObjectMapper;

/**
 * 가이드 페이지 첫 HTML — 앱 HTML 틀의 머리 정보를 이 회차 값으로 바꾸고, 앱 자리에 가이드 본문을 넣는다.
 *
 * <p><b>머리</b>: 제목·설명·대표 주소·언어판 주소는 웹({@code useDocumentHead})과 같은 규칙이다. 대표 주소·언어판·검색 제외 표시에는 웹이 쓰는
 * {@code data-yris-head} 표시를 붙인다 — 앱이 뜨면 그 표시가 붙은 태그를 지우고 다시 달므로, 붙이지 않으면 대표 주소가 두 개가 된다. 구조화 데이터에는
 * 붙이지 않는다 — 웹 가이드 화면은 구조화 데이터를 달지 않아서, 붙이면 앱이 뜨며 지우고 자바스크립트를 돌려 읽는 검색엔진에 남지 않는다. 공유 미리보기 태그는 틀의 사이트
 * 공통 값을 지우고 이 회차 값으로 단다.
 *
 * <p><b>본문</b>: {@code <div id="root">} 안에 {@code <main data-yris-ssr>}로 넣는다. 앱이 뜨면 {@code
 * createRoot}가 이 안을 통째로 바꾼다. 자바스크립트가 도는 브라우저는 틀의 머리 처리로 이 본문을 보이지 않게 둔다(웹 {@code index.html}).
 *
 * <p><b>준비 안 된 회차</b>(블록 0개)는 본문 없이 머리만 두고 검색 제외 표시를 단다. 웹도 같은 회차에 대표 주소를 달지 않고 검색 제외만 단다.
 *
 * <p><b>회차 이름은 표시 번호로</b>, 주소는 시즌 안 번호로 적는다(SPEC-FDH-371-api) — 「시즌 2 0화」의 주소는 {@code
 * /guide/2/1}이다.
 */
@Slf4j
final class GuidePageDocument {

  private static final String HEAD_MARKER = "data-yris-head";
  private static final String SSR_MARKER = "data-yris-ssr";

  private final GuidePageQuery query;
  private final GuideViewResult guide;
  private final EpisodeDisplayNumbersResult displayNumbers;
  private final GuidePageText text;
  private final String webOrigin;
  private final ObjectMapper objectMapper;

  GuidePageDocument(
      GuidePageQuery query,
      GuideViewResult guide,
      EpisodeDisplayNumbersResult displayNumbers,
      String webOrigin,
      ObjectMapper objectMapper) {
    this.query = query;
    this.guide = guide;
    this.displayNumbers = displayNumbers;
    this.text = GuidePageText.of(query.language());
    this.webOrigin = webOrigin;
    this.objectMapper = objectMapper;
  }

  /** 틀에 이 회차를 채운 문서. */
  String render(String templateHtml) {
    Document document = Jsoup.parse(templateHtml);
    document.outputSettings().prettyPrint(false);
    Element root = document.getElementById("root");
    if (root == null) {
      throw new IllegalStateException("앱 HTML 틀에 앱 자리(#root)가 없습니다");
    }
    String episodeLabel = episodeLabel(query.season(), query.episode());
    String title = text.title(guide.anime().title(), episodeLabel);
    String description = text.description(guide.anime().title(), episodeLabel);
    boolean ready = !guide.blocks().isEmpty();

    document.selectFirst("html").attr("lang", query.language().code());
    writeHead(document.head(), title, description, episodeLabel, ready);
    if (ready) {
      writeBody(root, title, description);
    }
    return document.outerHtml();
  }

  private void writeHead(
      Element head, String title, String description, String episodeLabel, boolean ready) {
    head.ownerDocument().title(text.documentTitle(title));
    Element descriptionMeta = head.selectFirst("meta[name=description]");
    if (descriptionMeta == null) {
      descriptionMeta = head.appendElement("meta").attr("name", "description");
    }
    descriptionMeta.attr("content", description);
    head.select("meta[property^=og:], meta[name^=twitter:]").remove();

    if (ready) {
      head.appendElement("link")
          .attr("rel", "canonical")
          .attr("href", canonicalUrl())
          .attr(HEAD_MARKER, "");
      for (String language : List.of("ko", "en")) {
        alternate(head, language, pageUrl() + "?lang=" + language);
      }
      alternate(head, "x-default", pageUrl());
    } else {
      head.appendElement("meta")
          .attr("name", "robots")
          .attr("content", "noindex")
          .attr(HEAD_MARKER, "");
    }

    property(head, "og:type", "article");
    property(head, "og:site_name", "Yris");
    property(head, "og:title", text.documentTitle(title));
    property(head, "og:description", description);
    property(head, "og:url", canonicalUrl());
    String cover = guide.anime().coverAssetUrl();
    if (cover != null && !cover.isBlank()) {
      property(head, "og:image", cover);
    } else {
      property(head, "og:image", webOrigin + "/og-image.jpg");
      property(head, "og:image:width", "1200");
      property(head, "og:image:height", "630");
    }
    property(head, "og:locale", text.ogLocale());
    head.appendElement("meta").attr("name", "twitter:card").attr("content", "summary_large_image");

    if (ready) {
      Element script = head.appendElement("script").attr("type", "application/ld+json");
      script.appendChild(new DataNode(structuredData(title, description, episodeLabel)));
    }
  }

  private void writeBody(Element root, String title, String description) {
    root.empty();
    Element article = root.appendElement("main").attr(SSR_MARKER, "").appendElement("article");
    article.appendElement("h1").appendText(title);
    article.appendElement("p").appendText(description);

    GuideBlockHtml blocks = new GuideBlockHtml(text, displayNumbers);
    for (GuideBlockResult block : guide.blocks()) {
      Element section = new Element("section").attr("id", block.type());
      section.appendElement("h2").appendText(text.blockName(block.type()));
      try {
        blocks.append(section, block.type(), objectMapper.readTree(block.view()));
      } catch (RuntimeException unreadable) {
        // 블록 하나 때문에 페이지를 깨지 않는다 — 앱 화면도 그 블록만 빼고 그린다.
        log.warn(
            "가이드 페이지 블록을 글로 옮기지 못해 뺍니다: animeId={}, type={}",
            guide.anime().animeId(),
            block.type(),
            unreadable);
        continue;
      }
      if (section.childrenSize() == 1) {
        // 제목뿐인 구역은 싣지 않는다 — 비어 있는 블록(예: 아직 능력이 없는 능력 정리)이 검색에 빈 제목만 남긴다.
        continue;
      }
      article.appendChild(section);
    }

    Element nav = article.appendElement("nav");
    episodeLink(nav, text.previousEpisode(), guide.episode().prev());
    episodeLink(nav, text.nextEpisode(), guide.episode().next());
    nav.appendElement("a")
        .attr("href", "/anime" + languageQuery())
        .appendText(text.animeListName());

    Element sources = article.appendElement("footer").appendElement("p");
    for (SourcePiece piece : text.sources()) {
      if (piece.href() == null) {
        sources.appendText(piece.text());
      } else {
        sources.appendElement("a").attr("href", piece.href()).appendText(piece.text());
      }
    }
  }

  /** 회차 이름 — 시즌 안 번호를 표시 번호로 바꿔 적는다. */
  private String episodeLabel(int season, int episode) {
    return text.episodeLabel(season, displayNumbers.displayOf(season, episode));
  }

  private void episodeLink(Element nav, String label, EpisodeLinkResult link) {
    if (link == null) {
      return;
    }
    nav.appendElement("a")
        .attr("href", episodePath(link.seasonNumber(), link.episodeNumber()) + languageQuery())
        .appendText(label + ": " + episodeLabel(link.seasonNumber(), link.episodeNumber()));
    nav.appendText(" ");
  }

  /**
   * 경로 표시(Yris → 작품 목록 → 이 회차)와 글 정보. 작품 하나만 보여 주는 화면이 웹에 없어 작품 단계는 두지 않는다. 글 안의 {@code </}는 스크립트
   * 끝으로 읽히지 않게 바꾼다.
   */
  private String structuredData(String title, String description, String episodeLabel) {
    List<Map<String, Object>> crumbs = new ArrayList<>();
    crumbs.add(crumb(1, "Yris", webOrigin + "/" + languageQuery()));
    crumbs.add(crumb(2, text.animeListName(), webOrigin + "/anime" + languageQuery()));
    crumbs.add(crumb(3, guide.anime().title() + " " + episodeLabel, canonicalUrl()));
    Map<String, Object> breadcrumb = new LinkedHashMap<>();
    breadcrumb.put("@type", "BreadcrumbList");
    breadcrumb.put("itemListElement", crumbs);

    Map<String, Object> series = new LinkedHashMap<>();
    series.put("@type", "TVSeries");
    series.put("name", guide.anime().title());
    Map<String, Object> publisher = new LinkedHashMap<>();
    publisher.put("@type", "Organization");
    publisher.put("name", "Yris");
    publisher.put("url", webOrigin + "/");
    Map<String, Object> article = new LinkedHashMap<>();
    article.put("@type", "Article");
    article.put("headline", title);
    article.put("description", description);
    article.put("inLanguage", query.language().code());
    article.put("url", canonicalUrl());
    article.put("mainEntityOfPage", canonicalUrl());
    article.put("about", series);
    article.put("publisher", publisher);

    Map<String, Object> graph = new LinkedHashMap<>();
    graph.put("@context", "https://schema.org");
    graph.put("@graph", List.of(breadcrumb, article));
    return objectMapper.writeValueAsString(graph).replace("</", "<\\/");
  }

  private static Map<String, Object> crumb(int position, String name, String url) {
    Map<String, Object> crumb = new LinkedHashMap<>();
    crumb.put("@type", "ListItem");
    crumb.put("position", position);
    crumb.put("name", name);
    crumb.put("item", url);
    return crumb;
  }

  private static void property(Element head, String property, String content) {
    head.appendElement("meta").attr("property", property).attr("content", content);
  }

  private static void alternate(Element head, String hreflang, String href) {
    head.appendElement("link")
        .attr("rel", "alternate")
        .attr("hreflang", hreflang)
        .attr("href", href)
        .attr(HEAD_MARKER, "");
  }

  /** 쿼리 없는 이 회차 주소 — 언어를 정하지 않는 대표 주소(x-default)다. */
  private String pageUrl() {
    return webOrigin + episodePath(query.season(), query.episode());
  }

  /** 대표 주소 — 주소에 {@code lang}이 있었으면 그 {@code lang}만 남긴다(웹과 같은 규칙). */
  private String canonicalUrl() {
    return pageUrl() + languageQuery();
  }

  private String episodePath(int season, int episode) {
    return "/anime/%d/guide/%d/%d".formatted(guide.anime().animeId(), season, episode);
  }

  private String languageQuery() {
    return query.languageInAddress() ? "?lang=" + query.language().code() : "";
  }
}
