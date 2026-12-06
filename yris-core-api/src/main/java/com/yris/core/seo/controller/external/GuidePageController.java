package com.yris.core.seo.controller.external;

import com.yris.core.common.Language;
import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.seo.dto.interdomain.query.GuidePageQuery;
import com.yris.core.seo.service.GuidePageService;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가이드 페이지 첫 HTML — 사용자 웹 CloudFront가 {@code /anime/*}{@code /guide/*} 요청을 이 경로로 넘긴다. 이 서버가 답하지 못하면
 * CloudFront가 S3의 앱 HTML로 넘어간다.
 *
 * <p>앱 API가 아니라 브라우저·로봇이 받는 문서라 HTML로 답한다. 경로 마디가 숫자가 아니거나 0 이하면 400 대신 404다 — CloudFront가 404를 사이트
 * 전체 SPA 폴백으로 바꿔 앱의 「없는 화면」을 띄우는데, 400은 그대로 사용자에게 간다.
 *
 * <p>CloudFront는 최대 한 시간 두고({@code s-maxage}), 브라우저는 매번 다시 확인한다({@code max-age=0}). 게시하면 어드민 서버가 그
 * 작품 주소의 CloudFront 캐시를 지운다.
 */
@RestController
public class GuidePageController {

  static final MediaType TEXT_HTML_UTF8 =
      new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

  static final String CACHE_CONTROL = "public, max-age=0, s-maxage=3600";

  /**
   * 주소에 {@code lang}이 없을 때 첫 HTML의 언어 — 한국어다.
   *
   * <p>앱은 저장값·브라우저 언어가 없으면 영어로 그리지만, 첫 HTML을 읽는 쪽은 대부분 한국어 사용자에게 닿는다. {@code lang} 없이 들어온 탭은 화면 안
   * 링크에도 {@code lang}이 붙지 않아, 그 사용자가 메신저에 공유한 주소의 미리보기와 네이버 수집기가 이 언어를 본다. 자바스크립트를 돌려 읽는 Google은 앱이
   * 그린 언어를 쓰고, 이 주소는 sitemap에 없어(언어별 주소만 싣는다) 색인 언어를 가르지 않는다.
   */
  static final Language DEFAULT_LANGUAGE = Language.KO;

  private final GuidePageService guidePageService;

  public GuidePageController(GuidePageService guidePageService) {
    this.guidePageService = guidePageService;
  }

  @GetMapping("/v1/web-pages/anime/{animeId}/guide/{season}/{episode}")
  ResponseEntity<String> getGuidePage(
      @PathVariable String animeId,
      @PathVariable String season,
      @PathVariable String episode,
      @RequestParam(name = "lang", required = false) String lang) {
    Optional<Language> language = Language.from(lang);
    String html =
        guidePageService
            .render(
                new GuidePageQuery(
                    positive(animeId),
                    Math.toIntExact(positive(season)),
                    Math.toIntExact(positive(episode)),
                    language.orElse(DEFAULT_LANGUAGE),
                    language.isPresent()))
            .html();
    return ResponseEntity.ok()
        .contentType(TEXT_HTML_UTF8)
        .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
        .body(html);
  }

  private static long positive(String segment) {
    try {
      long value = Long.parseLong(segment);
      if (value > 0 && value <= Integer.MAX_VALUE) {
        return value;
      }
    } catch (NumberFormatException notNumber) {
      // 아래에서 404로 접는다.
    }
    throw new ResourceNotFoundException("가이드 주소의 번호가 올바르지 않다: " + segment);
  }
}
