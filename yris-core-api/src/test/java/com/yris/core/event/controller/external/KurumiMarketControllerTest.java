package com.yris.core.event.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.IndexQuote;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.MarketStatus;
import com.yris.core.event.exception.KurumiMarketUnavailableException;
import com.yris.core.event.service.KurumiMarketService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 「오늘의 시장」 웹 경계 — 로그인 없이 읽고, 응답 모양이 화면과 맞춘 계약 그대로이고, 줄 값이 없으면 503. */
@WebMvcTest(KurumiMarketController.class)
class KurumiMarketControllerTest {

  private static final String PATH = "/v1/events/kurumi/market";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private KurumiMarketService kurumiMarketService;

  @Test
  @DisplayName("로그인 없이 읽고, 지수는 코스피·코스닥 순서에 숫자로, 장 상태는 OPEN|CLOSED, 기준 시각은 UTC다")
  void returnsMarketWithoutLogin() {
    given(kurumiMarketService.market())
        .willReturn(
            new KurumiMarketResult(
                List.of(
                    new IndexQuote(
                        "KOSPI",
                        new BigDecimal("2580.12"),
                        new BigDecimal("-47.30"),
                        new BigDecimal("-1.80")),
                    new IndexQuote(
                        "KOSDAQ",
                        new BigDecimal("742.55"),
                        new BigDecimal("3.10"),
                        new BigDecimal("0.42"))),
                MarketStatus.OPEN,
                Instant.parse("2026-10-29T05:20:00Z")));

    MvcTestResult result = mvc.get().uri(PATH).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {
              "indices": [
                { "code": "KOSPI",  "value": 2580.12, "change": -47.30, "changeRate": -1.80 },
                { "code": "KOSDAQ", "value": 742.55,  "change": 3.10,   "changeRate": 0.42 }
              ],
              "marketStatus": "OPEN",
              "asOf": "2026-10-29T05:20:00Z"
            }
            """);
    assertThat(result).bodyText().contains("\"change\":-47.30", "\"changeRate\":-1.80");
  }

  @Test
  @DisplayName("마감이면 CLOSED다")
  void closedMarket() {
    given(kurumiMarketService.market())
        .willReturn(
            new KurumiMarketResult(
                List.of(
                    new IndexQuote(
                        "KOSPI",
                        new BigDecimal("5937.66"),
                        new BigDecimal("-74.78"),
                        new BigDecimal("-1.24")),
                    new IndexQuote(
                        "KOSDAQ",
                        new BigDecimal("753.23"),
                        new BigDecimal("-18.05"),
                        new BigDecimal("-2.34"))),
                MarketStatus.CLOSED,
                Instant.parse("2026-10-29T07:15:00Z")));

    MvcTestResult result = mvc.get().uri(PATH).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.marketStatus").isEqualTo("CLOSED");
  }

  @Test
  @DisplayName("줄 값이 없으면 503 event-market-unavailable이다")
  void unavailable() {
    given(kurumiMarketService.market()).willThrow(new KurumiMarketUnavailableException());

    MvcTestResult result = mvc.get().uri(PATH).exchange();

    assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("event-market-unavailable");
  }
}
