package com.yris.core.seo.controller.external;

import static com.yris.core.seo.controller.external.SitemapXml.SITEMAP_NAMESPACE;
import static com.yris.core.seo.controller.external.SitemapXml.XHTML_NAMESPACE;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.Language;
import com.yris.core.seo.dto.interdomain.result.SitemapIndexResult.Sitemap;
import com.yris.core.seo.dto.interdomain.result.SitemapResult.Page;
import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * sitemap XML의 형식 — 화면마다 언어별 두 항목, 항목마다 언어판 표시 셋, 이스케이프, 목차.
 *
 * <p>문자열 일치가 아니라 네임스페이스를 아는 파서로 되읽어 단언한다. 검색엔진도 그렇게 읽으므로, 들여쓰기·속성 순서 같은 무해한 차이에 테스트가 흔들리지 않고 이름공간
 * 선언이 빠지는 것 같은 실제 고장은 잡힌다.
 */
class SitemapXmlTest {

  private static final String HOME = "https://yris.live/";
  private static final String GUIDE = "https://yris.live/anime/3/guide/2/1";

  @Test
  @DisplayName("sitemaps.org 기본 이름공간과 xhtml 이름공간을 선언한 UTF-8 문서다")
  void declaresNamespaces() {
    String xml = SitemapXml.write(pages(HOME));

    assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
    Element root = parse(xml).getDocumentElement();
    assertThat(root.getNamespaceURI()).isEqualTo(SITEMAP_NAMESPACE);
    assertThat(root.getLocalName()).isEqualTo("urlset");
    assertThat(root.lookupNamespaceURI("xhtml")).isEqualTo(XHTML_NAMESPACE);
  }

  @Test
  @DisplayName("화면마다 ?lang=ko·?lang=en 두 항목을 그 순서로 싣는다")
  void twoEntriesPerPage() {
    assertThat(locs(parse(SitemapXml.write(pages(HOME, GUIDE)))))
        .containsExactly(
            HOME + "?lang=ko", HOME + "?lang=en", GUIDE + "?lang=ko", GUIDE + "?lang=en");
  }

  @Test
  @DisplayName("두 항목 모두 ko·en·x-default 언어판을 달고, x-default는 쿼리 없는 주소다")
  void everyEntryCarriesThreeAlternates() {
    List<Element> urls = urls(parse(SitemapXml.write(pages(GUIDE))));

    assertThat(urls).hasSize(2);
    for (Element url : urls) {
      assertThat(alternates(url))
          .containsExactly(
              new Alternate("alternate", "ko", GUIDE + "?lang=ko"),
              new Alternate("alternate", "en", GUIDE + "?lang=en"),
              new Alternate("alternate", "x-default", GUIDE));
    }
  }

  @Test
  @DisplayName("주소의 특수 문자를 본문과 속성 양쪽에서 이스케이프한다")
  void escapesSpecialCharacters() {
    String tricky = "https://yris.live/a&b<c>\"d";

    String xml = SitemapXml.write(pages(tricky));

    assertThat(xml).doesNotContain("a&b").contains("a&amp;b&lt;c&gt;");
    Document document = parse(xml);
    assertThat(locs(document)).containsExactly(tricky + "?lang=ko", tricky + "?lang=en");
    assertThat(alternates(urls(document).getFirst()))
        .contains(new Alternate("alternate", "x-default", tricky));
  }

  @Test
  @DisplayName("실을 화면이 없으면 항목 없는 목록이다")
  void emptyWhenNoPages() {
    assertThat(urls(parse(SitemapXml.write(List.of())))).isEmpty();
  }

  @Test
  @DisplayName("목차는 sitemaps.org 기본 이름공간의 sitemapindex이고, 파일마다 sitemap 항목 하나를 그 순서로 싣는다")
  void indexListsSitemapsInOrder() {
    String main = "https://yris.live/sitemaps/main.xml";
    String anime = "https://yris.live/sitemaps/anime-3.xml";

    String xml = SitemapXml.writeIndex(List.of(new Sitemap(main, null), new Sitemap(anime, null)));

    assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
    Document document = parse(xml);
    Element root = document.getDocumentElement();
    assertThat(root.getNamespaceURI()).isEqualTo(SITEMAP_NAMESPACE);
    assertThat(root.getLocalName()).isEqualTo("sitemapindex");
    assertThat(elements(root.getElementsByTagNameNS(SITEMAP_NAMESPACE, "sitemap"))).hasSize(2);
    assertThat(locs(document)).containsExactly(main, anime);
  }

  @Test
  @DisplayName("목차의 주소도 이스케이프한다")
  void indexEscapesSpecialCharacters() {
    String tricky = "https://yris.live/a&b<c>";

    String xml = SitemapXml.writeIndex(List.of(new Sitemap(tricky, null)));

    assertThat(xml).contains("a&amp;b&lt;c&gt;");
    assertThat(locs(parse(xml))).containsExactly(tricky);
  }

  @Test
  @DisplayName("수정일은 있는 언어의 항목에만 초 단위 UTC로 단다")
  void lastModifiedPerLanguage() {
    Instant ko = Instant.parse("2026-11-02T09:30:00.123456Z");

    Document document = parse(SitemapXml.write(List.of(new Page(GUIDE, Map.of(Language.KO, ko)))));

    List<Element> urls = urls(document);
    assertThat(lastModified(urls.get(0))).containsExactly("2026-11-02T09:30:00Z");
    assertThat(lastModified(urls.get(1))).isEmpty();
  }

  @Test
  @DisplayName("목차의 수정일은 있는 파일에만 단다")
  void indexLastModified() {
    String anime = "https://yris.live/sitemaps/anime-3.xml";

    Document document =
        parse(
            SitemapXml.writeIndex(
                List.of(
                    new Sitemap("https://yris.live/sitemaps/main.xml", null),
                    new Sitemap(anime, Instant.parse("2026-10-28T00:00:00Z")))));

    List<Element> sitemaps =
        elements(document.getElementsByTagNameNS(SITEMAP_NAMESPACE, "sitemap"));
    assertThat(lastModified(sitemaps.get(0))).isEmpty();
    assertThat(lastModified(sitemaps.get(1))).containsExactly("2026-10-28T00:00:00Z");
  }

  private static List<Page> pages(String... urls) {
    return Arrays.stream(urls).map(Page::withoutLastModified).toList();
  }

  private static List<String> lastModified(Element entry) {
    return elements(entry.getElementsByTagNameNS(SITEMAP_NAMESPACE, "lastmod")).stream()
        .map(Element::getTextContent)
        .toList();
  }

  /** 언어판 표시 한 줄 — {@code <xhtml:link rel hreflang href/>}. */
  private record Alternate(String rel, String hreflang, String href) {}

  private static List<Element> urls(Document document) {
    return elements(document.getDocumentElement().getElementsByTagNameNS(SITEMAP_NAMESPACE, "url"));
  }

  private static List<String> locs(Document document) {
    return elements(document.getElementsByTagNameNS(SITEMAP_NAMESPACE, "loc")).stream()
        .map(Element::getTextContent)
        .toList();
  }

  private static List<Alternate> alternates(Element url) {
    return elements(url.getElementsByTagNameNS(XHTML_NAMESPACE, "link")).stream()
        .map(
            link ->
                new Alternate(
                    link.getAttribute("rel"),
                    link.getAttribute("hreflang"),
                    link.getAttribute("href")))
        .toList();
  }

  private static List<Element> elements(NodeList nodes) {
    List<Element> elements = new ArrayList<>();
    for (int index = 0; index < nodes.getLength(); index++) {
      elements.add((Element) nodes.item(index));
    }
    return elements;
  }

  private static Document parse(String xml) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    } catch (ParserConfigurationException | SAXException | IOException unparsable) {
      throw new IllegalStateException("sitemap XML을 되읽지 못했습니다", unparsable);
    }
  }
}
