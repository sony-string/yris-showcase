package com.yris.core.banner.controller.external;

import com.yris.core.banner.dto.api.external.request.MainBannerRequest;
import com.yris.core.banner.dto.api.external.response.MainBannerItemResponse;
import com.yris.core.banner.dto.api.external.response.MainBannerResponse;
import com.yris.core.banner.dto.interdomain.query.MainBannerQuery;
import com.yris.core.banner.dto.interdomain.result.MainBannerItemResult;
import com.yris.core.banner.dto.interdomain.result.MainBannerResult;
import com.yris.core.banner.service.MainBannerService;
import com.yris.core.common.web.AcceptLanguages;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 메인 공지 배너 — 인증 없음(헤더가 와도 보지 않는다).
 *
 * <p>언어권은 사이트 언어({@code ?lang=})가 아니라 브라우저 언어다 — {@code Accept-Language}를 여기서만 읽어 {@link
 * AcceptLanguages#languageOf}로 판정한다(태그 하나라도 {@code ko*}면 한국어권, 헤더가 없거나 그 밖이면 영어권).
 *
 * <p>{@code no-store}: 저장한 순서가 다음 접속부터 보여야 해서 아예 저장하지 않게 한다. 응답이 헤더로 갈리므로 {@code Vary:
 * Accept-Language}도 함께 싣는다.
 */
@RestController
public class MainBannerController {

  private static final String COWATCH_TOP = "COWATCH_TOP";

  private final MainBannerService mainBannerService;

  public MainBannerController(MainBannerService mainBannerService) {
    this.mainBannerService = mainBannerService;
  }

  @GetMapping("/v1/main-banners")
  ResponseEntity<MainBannerResponse> getMainBanners(
      @Valid MainBannerRequest request,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
    MainBannerResult result =
        mainBannerService.load(
            new MainBannerQuery(AcceptLanguages.languageOf(acceptLanguage), request.device()));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .varyBy(HttpHeaders.ACCEPT_LANGUAGE)
        .body(
            new MainBannerResponse(
                result.spotlightOn(),
                result.items().stream().map(MainBannerController::toResponse).toList()));
  }

  private static MainBannerItemResponse toResponse(MainBannerItemResult item) {
    if (COWATCH_TOP.equals(item.kind())) {
      return new MainBannerItemResponse.CowatchTop(item.id(), item.kind());
    }
    return new MainBannerItemResponse.Image(
        item.id(),
        item.kind(),
        item.imageUrl(),
        item.linkUrl(),
        item.title(),
        item.description(),
        item.ctaLabel());
  }
}
