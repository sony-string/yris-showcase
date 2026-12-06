package com.yris.core.banner.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.core.banner.dto.interdomain.query.EventListQuery;
import com.yris.core.banner.dto.interdomain.result.EventListItemResult;
import com.yris.core.banner.dto.interdomain.result.EventListResult;
import com.yris.core.banner.service.EventListService;
import com.yris.core.common.Language;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 이벤트 목록 조회의 웹 경계 — 언어권 판정 · 캐시 헤더 · 응답 모양(core-web #179). */
@WebMvcTest(EventListController.class)
class EventListControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private EventListService eventListService;

  @ParameterizedTest(name = "[{index}] Accept-Language={0} → {1}")
  @CsvSource(
      nullValues = "NONE",
      value = {"'en-US,ko;q=0.8', KO", "ko-KR, KO", "en-US, EN", "NONE, EN"})
  @DisplayName("언어권은 Accept-Language로 정해 서비스에 넘긴다 — ko* 태그가 하나라도 있으면 한국어권, 헤더가 없으면 영어권")
  void languageFromAcceptLanguage(String acceptLanguage, Language expected) {
    given(eventListService.load(any())).willReturn(new EventListResult(false, List.of()));

    var request = mvc.get().uri("/v1/event-list");
    if (acceptLanguage != null) {
      request = request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
    }
    assertThat(request).hasStatusOk();

    then(eventListService).should().load(new EventListQuery(expected));
  }

  @Test
  @DisplayName(
      "정상 조회는 Cache-Control: no-store이고 Vary: Accept-Language다 — 빈 목록은 hasNew false·items []")
  void noStoreAndEmpty() {
    given(eventListService.load(any())).willReturn(new EventListResult(false, List.of()));

    MvcTestResult result = mvc.get().uri("/v1/event-list").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    // CORS 처리가 Origin 등을 먼저 싣는다 — 값 목록에 들어 있는지만 본다.
    assertThat(result.getResponse().getHeaders(HttpHeaders.VARY))
        .contains(HttpHeaders.ACCEPT_LANGUAGE);
    assertThat(result).bodyJson().extractingPath("$.hasNew").isEqualTo(false);
    assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
  }

  @Test
  @DisplayName("카드는 계약 필드 그대로 — 없는 문구는 null로 싣고 NEW는 isNew 키로 나간다")
  void itemShape() {
    given(eventListService.load(any()))
        .willReturn(
            new EventListResult(
                true,
                List.of(
                    new EventListItemResult(
                        2,
                        "https://cdn.test.example/main-banner/2/pc.webp",
                        "https://cdn.test.example/main-banner/2/mobile.webp",
                        "/event/watch-type",
                        "제목",
                        null,
                        null,
                        true))));

    MvcTestResult result = mvc.get().uri("/v1/event-list").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {"hasNew": true,
             "items": [
               {"bannerId": 2,
                "imagePcUrl": "https://cdn.test.example/main-banner/2/pc.webp",
                "imageMobileUrl": "https://cdn.test.example/main-banner/2/mobile.webp",
                "linkUrl": "/event/watch-type",
                "title": "제목", "description": null, "ctaLabel": null,
                "isNew": true}
             ]}
            """);
  }
}
