package com.yris.core.seo.controller.external;

import com.yris.core.seo.service.SitemapService;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 검색엔진용 주소 목록(sitemap) — 검색 로봇이 로그인 없이 읽는다. 목차 하나와 그 목차가 가리키는 고정 화면 파일·작품 파일이다.
 *
 * <p>경로가 복수 명사 규약이 아니라 관례 파일 이름({@code sitemap.xml})인 것은 앱이 아니라 크롤러가 읽는 파일이기 때문이다. {@code /v1} 아래에
 * 두는 것은 공개 로드밸런서가 {@code /auth/*}·{@code /v1/*}만 이 서버로 넘기기 때문이고, 사용자 웹의 robots.txt가 목차 주소를 가리킨다.
 * 사용자 웹의 CloudFront가 {@code /sitemap.xml}·{@code /sitemaps/*}를 이 서버의 {@code /v1} 아래로 넘긴다.
 *
 * <p>응답 형식을 매핑의 {@code produces}로 걸지 않고 응답에 직접 싣는다. {@code produces}는 요청의 {@code Accept}가 맞지 않으면
 * 406으로 거절하는데, 로봇마다 보내는 {@code Accept}가 제각각이라 그 협상 때문에 목록을 못 받는 로봇이 생길 수 있다.
 *
 * <p>공개 캐시를 한 시간 허용한다. 게시가 목록에 늦게 반영될 수 있는 상한이 한 시간이 되는 대신, 로봇이 자주 다시 받아도 작품마다 저장소를 다시 읽지 않는다.
 */
@RestController
public class SitemapController {

  static final MediaType APPLICATION_XML_UTF8 =
      new MediaType(MediaType.APPLICATION_XML, StandardCharsets.UTF_8);

  static final String CACHE_CONTROL = "public, max-age=3600";

  private final SitemapService sitemapService;

  public SitemapController(SitemapService sitemapService) {
    this.sitemapService = sitemapService;
  }

  @GetMapping("/v1/sitemap.xml")
  ResponseEntity<String> getSitemapIndex() {
    return xml(SitemapXml.writeIndex(sitemapService.buildIndex().sitemaps()));
  }

  @GetMapping("/v1/sitemaps/main.xml")
  ResponseEntity<String> getMainSitemap() {
    return xml(SitemapXml.write(sitemapService.buildMain().pages()));
  }

  /** 목차에 없는 작품은 404다 — 공개 목록에 없거나 볼 수 있는 가이드가 없다고 판정된 작품. */
  @GetMapping("/v1/sitemaps/anime-{animeId}.xml")
  ResponseEntity<String> getAnimeSitemap(@PathVariable long animeId) {
    return xml(SitemapXml.write(sitemapService.buildAnime(animeId).pages()));
  }

  private static ResponseEntity<String> xml(String body) {
    return ResponseEntity.ok()
        .contentType(APPLICATION_XML_UTF8)
        .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
        .body(body);
  }
}
