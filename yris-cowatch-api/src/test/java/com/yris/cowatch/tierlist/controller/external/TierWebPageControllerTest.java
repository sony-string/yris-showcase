package com.yris.cowatch.tierlist.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.yris.cowatch.tierlist.dto.interdomain.result.TierOgImageResult;
import com.yris.cowatch.tierlist.service.TierErrorCode;
import com.yris.cowatch.tierlist.service.TierException;
import com.yris.cowatch.tierlist.service.TierWebPageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** 공유 미리보기 HTTP 경계 — 응답 형식·캐시 헤더·오류 매핑(SPEC-FDH-392-og-page §2). */
@WebMvcTest(controllers = TierWebPageController.class)
class TierWebPageControllerTest {

  static final String BOARD_ID = "t_" + "0".repeat(31) + "1";

  @Autowired private MockMvcTester mvc;
  @MockitoBean private TierWebPageService webPageService;

  @Test
  @DisplayName("첫 HTML은 200 text/html UTF-8이고 CloudFront만 60초 든다 — share_lang을 서비스에 넘긴다")
  void servesPage() {
    when(webPageService.page(BOARD_ID, "en"))
        .thenReturn("<!doctype html><html lang=\"en\"></html>");

    assertThat(mvc.get().uri("/v1/web-pages/event/tierlists/{id}?share_lang=en", BOARD_ID))
        .hasStatusOk()
        .hasContentType("text/html;charset=UTF-8")
        .hasHeader("Cache-Control", "max-age=0, public, s-maxage=60")
        .hasBodyTextEqualTo("<!doctype html><html lang=\"en\"></html>");
  }

  @Test
  @DisplayName("없는 티어표는 404 tier-board-not-found, 틀을 못 읽으면 503 web-page-unavailable이다")
  void mapsErrors() {
    when(webPageService.page(BOARD_ID, null))
        .thenThrow(new TierException(TierErrorCode.BOARD_NOT_FOUND));
    when(webPageService.page("t_" + "0".repeat(32), null))
        .thenThrow(new TierException(TierErrorCode.WEB_PAGE_UNAVAILABLE));

    assertThat(mvc.get().uri("/v1/web-pages/event/tierlists/{id}", BOARD_ID))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-board-not-found");
    assertThat(mvc.get().uri("/v1/web-pages/event/tierlists/{id}", "t_" + "0".repeat(32)))
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("web-page-unavailable");
  }

  @Test
  @DisplayName("지금 판 그림은 200 image/png이고 오래 들어도 되는 immutable이다")
  void servesImage() {
    byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
    when(webPageService.image(BOARD_ID, "0123456789ab")).thenReturn(TierOgImageResult.drawn(png));

    assertThat(mvc.get().uri("/v1/web-pages/event/tierlists/{id}/og/0123456789ab.png", BOARD_ID))
        .hasStatusOk()
        .hasContentType("image/png")
        .hasHeader("Cache-Control", "max-age=86400, public, s-maxage=31536000, immutable")
        .body()
        .isEqualTo(png);
  }

  @Test
  @DisplayName("옮겨 갈 때는 302 Location이고 1분만 든다")
  void redirectsImage() {
    when(webPageService.image(BOARD_ID, "000000000000"))
        .thenReturn(TierOgImageResult.redirect("https://yris.live/og-image.jpg"));

    assertThat(mvc.get().uri("/v1/web-pages/event/tierlists/{id}/og/000000000000.png", BOARD_ID))
        .hasStatus(HttpStatus.FOUND)
        .hasHeader("Location", "https://yris.live/og-image.jpg")
        .hasHeader("Cache-Control", "max-age=60, public");
  }
}
