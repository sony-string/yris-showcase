package com.yris.core.banner.controller.external;

import com.yris.core.banner.dto.api.external.response.EventListItemResponse;
import com.yris.core.banner.dto.api.external.response.EventListResponse;
import com.yris.core.banner.dto.interdomain.query.EventListQuery;
import com.yris.core.banner.dto.interdomain.result.EventListItemResult;
import com.yris.core.banner.dto.interdomain.result.EventListResult;
import com.yris.core.banner.service.EventListService;
import com.yris.core.common.web.AcceptLanguages;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이벤트 목록({@code /event}) — 인증 없음(헤더가 와도 보지 않는다). core-web #179.
 *
 * <p>문구의 언어권은 메인 공지 배너와 같다 — 사이트 언어({@code ?lang=})가 아니라 브라우저 언어다. {@code Accept-Language}를 여기서만 읽어
 * {@link AcceptLanguages#languageOf}로 판정한다(태그 하나라도 {@code ko*}면 한국어권, 헤더가 없거나 그 밖이면 영어권).
 *
 * <p>{@code no-store}: 어드민이 저장한 순서·NEW가 다음 접속부터 보여야 해서 아예 저장하지 않게 한다. 응답이 헤더로 갈리므로 {@code Vary:
 * Accept-Language}도 함께 싣는다.
 */
@RestController
public class EventListController {

  private final EventListService eventListService;

  public EventListController(EventListService eventListService) {
    this.eventListService = eventListService;
  }

  @GetMapping("/v1/event-list")
  ResponseEntity<EventListResponse> getEventList(
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
    EventListResult result =
        eventListService.load(new EventListQuery(AcceptLanguages.languageOf(acceptLanguage)));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .varyBy(HttpHeaders.ACCEPT_LANGUAGE)
        .body(
            new EventListResponse(
                result.hasNew(),
                result.items().stream().map(EventListController::toResponse).toList()));
  }

  private static EventListItemResponse toResponse(EventListItemResult item) {
    return new EventListItemResponse(
        item.bannerId(),
        item.imagePcUrl(),
        item.imageMobileUrl(),
        item.linkUrl(),
        item.title(),
        item.description(),
        item.ctaLabel(),
        item.isNew());
  }
}
