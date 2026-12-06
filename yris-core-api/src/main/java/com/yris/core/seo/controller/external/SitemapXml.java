package com.yris.core.seo.controller.external;

import com.yris.core.common.Language;
import com.yris.core.seo.dto.interdomain.result.SitemapIndexResult.Sitemap;
import com.yris.core.seo.dto.interdomain.result.SitemapResult.Page;
import java.io.StringWriter;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * sitemaps.org 형식의 XML — 목차({@code sitemapindex})와 주소 목록({@code urlset}). 주소 목록은 화면마다 언어별 주소 두 항목과
 * 언어판 표시를 쓴다.
 *
 * <p>검색 로봇은 언어 설정 없이 들어오므로 브라우저 언어 감지만으로는 한 언어판만 색인된다. 그래서 화면마다 {@code ?lang=ko}·{@code ?lang=en}
 * 주소를 각각 항목으로 싣고, 모든 항목에 두 언어판과 언어를 정하지 않는 대표 주소({@code x-default})를 서로의 언어판으로 단다.
 *
 * <p>수정일({@code <lastmod>})은 있는 항목에만 초 단위 UTC(W3C Datetime)로 단다. 화면 항목은 언어마다 수정일이 다를 수 있다.
 *
 * <p>문자열을 이어 붙이지 않고 StAX 작성기로 쓴다. 작성기가 본문과 속성 값을 이스케이프하므로 설정값이나 경로에 {@code &} 같은 문자가 들어와도 문서가 깨지지
 * 않는다.
 */
final class SitemapXml {

  static final String SITEMAP_NAMESPACE = "http://www.sitemaps.org/schemas/sitemap/0.9";
  static final String XHTML_NAMESPACE = "http://www.w3.org/1999/xhtml";

  /** 언어판 순서 — 화면 하나의 항목도 이 순서로 쓴다. */
  private static final List<Language> LANGUAGES = List.of(Language.KO, Language.EN);

  private static final XMLOutputFactory OUTPUT_FACTORY = XMLOutputFactory.newFactory();

  private SitemapXml() {}

  /**
   * 목차 — 파일마다 {@code <sitemap><loc>} 한 항목.
   *
   * @param sitemaps 목차가 가리키는 파일, 싣는 순서 그대로
   */
  static String writeIndex(List<Sitemap> sitemaps) {
    StringWriter out = new StringWriter();
    try {
      XMLStreamWriter xml = OUTPUT_FACTORY.createXMLStreamWriter(out);
      xml.writeStartDocument("UTF-8", "1.0");
      xml.writeStartElement("sitemapindex");
      xml.writeDefaultNamespace(SITEMAP_NAMESPACE);
      for (Sitemap sitemap : sitemaps) {
        xml.writeStartElement("sitemap");
        xml.writeStartElement("loc");
        xml.writeCharacters(sitemap.url());
        xml.writeEndElement();
        writeLastModified(xml, sitemap.lastModified());
        xml.writeEndElement();
      }
      xml.writeEndElement();
      xml.writeEndDocument();
      xml.close();
    } catch (XMLStreamException writeFailed) {
      throw new IllegalStateException("sitemap 목차 XML을 쓰지 못했습니다", writeFailed);
    }
    return out.toString();
  }

  /**
   * @param pages 화면마다 쿼리 없는 절대 주소 — 그대로 {@code x-default}가 되고, 뒤에 {@code ?lang=}을 붙여 언어별 주소를 만든다
   */
  static String write(List<Page> pages) {
    StringWriter out = new StringWriter();
    try {
      XMLStreamWriter xml = OUTPUT_FACTORY.createXMLStreamWriter(out);
      xml.writeStartDocument("UTF-8", "1.0");
      xml.writeStartElement("urlset");
      xml.writeDefaultNamespace(SITEMAP_NAMESPACE);
      xml.writeNamespace("xhtml", XHTML_NAMESPACE);
      for (Page page : pages) {
        for (Language language : LANGUAGES) {
          writeEntry(xml, page.url(), language, page.lastModified().get(language));
        }
      }
      xml.writeEndElement();
      xml.writeEndDocument();
      xml.close();
    } catch (XMLStreamException writeFailed) {
      throw new IllegalStateException("sitemap XML을 쓰지 못했습니다", writeFailed);
    }
    return out.toString();
  }

  private static void writeEntry(
      XMLStreamWriter xml, String pageUrl, Language entryLanguage, Instant lastModified)
      throws XMLStreamException {
    xml.writeStartElement("url");
    xml.writeStartElement("loc");
    xml.writeCharacters(localized(pageUrl, entryLanguage));
    xml.writeEndElement();
    writeLastModified(xml, lastModified);
    for (Language language : LANGUAGES) {
      writeAlternate(xml, language.code(), localized(pageUrl, language));
    }
    writeAlternate(xml, "x-default", pageUrl);
    xml.writeEndElement();
  }

  private static void writeLastModified(XMLStreamWriter xml, Instant lastModified)
      throws XMLStreamException {
    if (lastModified == null) {
      return;
    }
    xml.writeStartElement("lastmod");
    xml.writeCharacters(lastModified.truncatedTo(ChronoUnit.SECONDS).toString());
    xml.writeEndElement();
  }

  private static void writeAlternate(XMLStreamWriter xml, String hreflang, String href)
      throws XMLStreamException {
    xml.writeEmptyElement("xhtml", "link", XHTML_NAMESPACE);
    xml.writeAttribute("rel", "alternate");
    xml.writeAttribute("hreflang", hreflang);
    xml.writeAttribute("href", href);
  }

  private static String localized(String pageUrl, Language language) {
    return pageUrl + "?lang=" + language.code();
  }
}
