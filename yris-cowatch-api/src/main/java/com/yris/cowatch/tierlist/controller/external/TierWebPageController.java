package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.tierlist.dto.interdomain.result.TierOgImageResult;
import com.yris.cowatch.tierlist.service.TierWebPageService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 티어표 공유 미리보기 — 웹 CloudFront가 {@code yris.live/event/tierlists/*}를 이 경로 아래로 넘긴다(LD-13). 인증 없음.
 *
 * <p>첫 HTML은 CloudFront가 60초만 든다 — 제목을 바꿔도 캐시를 지우지 않는다. 그림은 주소에 판이 있어 오래 든다(LD-14). 옮겨 가는 302는 1분만
 * 든다.
 */
@RestController
public class TierWebPageController {

  private static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);
  private static final CacheControl PAGE_CACHE =
      CacheControl.maxAge(Duration.ZERO).cachePublic().sMaxAge(Duration.ofSeconds(60));
  private static final CacheControl IMAGE_CACHE =
      CacheControl.maxAge(Duration.ofDays(1))
          .cachePublic()
          .sMaxAge(Duration.ofDays(365))
          .immutable();
  private static final CacheControl REDIRECT_CACHE =
      CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic();

  private final TierWebPageService webPageService;

  public TierWebPageController(TierWebPageService webPageService) {
    this.webPageService = webPageService;
  }

  /** 첫 HTML — 없는 티어표는 404이고, CloudFront가 앱 HTML로 바꾼다. */
  @GetMapping("/v1/web-pages/event/tierlists/{boardId}")
  public ResponseEntity<String> page(
      @PathVariable String boardId,
      @RequestParam(name = "share_lang", required = false) String shareLang) {
    return ResponseEntity.ok()
        .contentType(HTML)
        .cacheControl(PAGE_CACHE)
        .body(webPageService.page(boardId, shareLang));
  }

  /** 미리보기 그림 — 지금 판이면 PNG, 아니면 지금 판 주소나 기본 그림으로 302. */
  @GetMapping("/v1/web-pages/event/tierlists/{boardId}/og/{version}.png")
  public ResponseEntity<byte[]> image(@PathVariable String boardId, @PathVariable String version) {
    TierOgImageResult result = webPageService.image(boardId, version);
    if (result.png() == null) {
      return ResponseEntity.status(HttpStatus.FOUND)
          .location(URI.create(result.location()))
          .cacheControl(REDIRECT_CACHE)
          .build();
    }
    return ResponseEntity.ok()
        .contentType(MediaType.IMAGE_PNG)
        .cacheControl(IMAGE_CACHE)
        .body(result.png());
  }
}
