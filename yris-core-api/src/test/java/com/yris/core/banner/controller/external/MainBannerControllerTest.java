package com.yris.core.banner.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.banner.dto.interdomain.query.MainBannerQuery;
import com.yris.core.banner.dto.interdomain.result.MainBannerItemResult;
import com.yris.core.banner.dto.interdomain.result.MainBannerResult;
import com.yris.core.banner.service.MainBannerService;
import com.yris.core.common.Language;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 메인 배너 조회의 웹 경계 — 쿼리 검증(케이스 3) · 언어권 판정 · 캐시 헤더(케이스 4) · 종류별 모양. */
@WebMvcTest(MainBannerController.class)
class MainBannerControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private MainBannerService mainBannerService;

  @Test
  @DisplayName("케이스 3 — 기기가 pc|mobile 밖이면 400이다")
  void rejectsUnknownDevice() {
    assertThat(mvc.get().uri("/v1/main-banners").param("device", "tablet"))
        .hasStatus(HttpStatus.BAD_REQUEST);
    then(mainBannerService).should(never()).load(any());
  }

  @Test
  @DisplayName("케이스 3 — 기기가 없으면 400이다")
  void rejectsMissingDevice() {
    assertThat(mvc.get().uri("/v1/main-banners")).hasStatus(HttpStatus.BAD_REQUEST);
    then(mainBannerService).should(never()).load(any());
  }

  @ParameterizedTest(name = "[{index}] Accept-Language={0} → {1}")
  @CsvSource(
      nullValues = "NONE",
      value = {"'en-US,ko;q=0.8', KO", "en-US, EN", "NONE, EN"})
  @DisplayName("언어권은 Accept-Language로 정해 서비스에 넘긴다 — ko* 태그가 하나라도 있으면 한국어권, 헤더가 없으면 영어권")
  void languageFromAcceptLanguage(String acceptLanguage, Language expected) {
    given(mainBannerService.load(any())).willReturn(new MainBannerResult(true, List.of()));

    var request = mvc.get().uri("/v1/main-banners").param("device", "pc");
    if (acceptLanguage != null) {
      request = request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
    }
    assertThat(request).hasStatusOk();

    then(mainBannerService).should().load(new MainBannerQuery(expected, "pc"));
  }

  @Test
  @DisplayName("케이스 4 — 정상 조회는 Cache-Control: no-store이고 Vary: Accept-Language다")
  void noStore() {
    given(mainBannerService.load(any())).willReturn(new MainBannerResult(true, List.of()));

    MvcTestResult result = mvc.get().uri("/v1/main-banners").param("device", "mobile").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    // CORS 처리가 Origin 등을 먼저 싣는다 — 값 목록에 들어 있는지만 본다.
    assertThat(result.getResponse().getHeaders(HttpHeaders.VARY))
        .contains(HttpHeaders.ACCEPT_LANGUAGE);
    assertThat(result).bodyJson().extractingPath("$.spotlightOn").isEqualTo(true);
    assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
  }

  @Test
  @DisplayName("1위 방 장은 id·kind만, 사진 장은 없는 문구를 null로 싣는다")
  void itemShapeByKind() {
    given(mainBannerService.load(any()))
        .willReturn(
            new MainBannerResult(
                false,
                List.of(
                    new MainBannerItemResult(1, "COWATCH_TOP", null, null, null, null, null),
                    new MainBannerItemResult(
                        7,
                        "IMAGE",
                        "https://cdn.test.example/main-banner/7/image.webp",
                        "/anime/1/guide",
                        "제목",
                        null,
                        null))));

    MvcTestResult result = mvc.get().uri("/v1/main-banners").param("device", "pc").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"spotlightOn": false,
             "items": [
               {"id": 1, "kind": "COWATCH_TOP"},
               {"id": 7, "kind": "IMAGE",
                "imageUrl": "https://cdn.test.example/main-banner/7/image.webp",
                "linkUrl": "/anime/1/guide", "title": "제목",
                "description": null, "ctaLabel": null}
             ]}
            """);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0]")
        .asMap()
        .containsOnlyKeys("id", "kind");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[1]")
        .asMap()
        .containsKeys("description", "ctaLabel");
  }
}
