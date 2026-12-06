package com.yris.core.event.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.IndexQuote;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.MarketStatus;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * 시장 지수 원천 읽기 — 네이버 응답 모양(쉼표 든 숫자 글자·부호·장 상태·서울 시각)을 지수 한 벌로 바꾼다.
 *
 * <p>네이버 대신 JDK 내장 {@code HttpServer}가 2026-10-29 실측 응답을 줄인 본문을 준다. 실제 HTTP를 타야 경로·JSON 읽기까지 함께 본다.
 */
class KurumiMarketSourceTest {

  private static final Instant NOW = Instant.parse("2026-10-29T08:00:00Z");

  private HttpServer server;
  private final Map<String, Integer> statuses = new ConcurrentHashMap<>();
  private final Map<String, String> bodies = new ConcurrentHashMap<>();

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/api/index/",
        exchange -> {
          String code = exchange.getRequestURI().getPath().split("/")[3];
          byte[] bytes = bodies.getOrDefault(code, "").getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
          exchange.sendResponseHeaders(statuses.getOrDefault(code, 200), bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    bodies.put("KOSPI", body("KOSPI", "5,937.66", "-74.78", "-1.24", "CLOSE", "16:15:00"));
    bodies.put("KOSDAQ", body("KOSDAQ", "753.23", "3.10", "0.42", "CLOSE", "16:15:00"));
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  @DisplayName("쉼표 든 숫자·음수·부호 없는 양수를 읽고, 코스피·코스닥 순서로 준다")
  void parsesNumbersInOrder() {
    KurumiMarketResult result = source().fetch();

    assertThat(result.indices())
        .containsExactly(
            new IndexQuote(
                "KOSPI",
                new BigDecimal("5937.66"),
                new BigDecimal("-74.78"),
                new BigDecimal("-1.24")),
            new IndexQuote(
                "KOSDAQ",
                new BigDecimal("753.23"),
                new BigDecimal("3.10"),
                new BigDecimal("0.42")));
  }

  @Test
  @DisplayName("천 단위 쉼표가 등락에도 붙어 오면 지운다")
  void stripsCommasInChange() {
    bodies.put("KOSPI", body("KOSPI", "2,580.12", "-1,047.30", "-28.87", "OPEN", "14:20:00"));

    assertThat(source().fetch().indices().getFirst().change())
        .isEqualByComparingTo(new BigDecimal("-1047.30"));
  }

  @Test
  @DisplayName("기준 시각은 서울 시각을 UTC로 바꾼 것이다")
  void convertsTradedAtToUtc() {
    assertThat(source().fetch().asOf()).isEqualTo(Instant.parse("2026-10-29T07:15:00Z"));
  }

  @Test
  @DisplayName("두 지수의 기준 시각이 다르면 늦은 쪽을 쓴다")
  void usesLaterTradedAt() {
    bodies.put("KOSDAQ", body("KOSDAQ", "753.23", "3.10", "0.42", "OPEN", "14:20:05"));
    bodies.put("KOSPI", body("KOSPI", "5,937.66", "-74.78", "-1.24", "OPEN", "14:20:00"));

    assertThat(source().fetch().asOf()).isEqualTo(Instant.parse("2026-10-29T05:20:05Z"));
  }

  @Test
  @DisplayName("기준 시각이 없으면 읽은 시각을 쓴다")
  void fallsBackToFetchedAtWithoutTradedAt() {
    bodies.put(
        "KOSPI",
        """
        {"closePrice":"5,937.66","compareToPreviousClosePrice":"-74.78","fluctuationsRatio":"-1.24"}""");
    bodies.put(
        "KOSDAQ",
        """
        {"closePrice":"753.23","compareToPreviousClosePrice":"3.10","fluctuationsRatio":"0.42",\
        "localTradedAt":"어제"}""");

    KurumiMarketResult result = source().fetch();

    assertThat(result.asOf()).isEqualTo(NOW);
    assertThat(result.marketStatus()).isEqualTo(MarketStatus.CLOSED);
  }

  @Test
  @DisplayName("원천 장 상태 OPEN은 장중, CLOSE는 마감이다")
  void mapsMarketStatus() {
    assertThat(source().fetch().marketStatus()).isEqualTo(MarketStatus.CLOSED);

    bodies.put("KOSPI", body("KOSPI", "5,937.66", "-74.78", "-1.24", "OPEN", "14:20:00"));
    bodies.put("KOSDAQ", body("KOSDAQ", "753.23", "3.10", "0.42", "OPEN", "14:20:00"));

    assertThat(source().fetch().marketStatus()).isEqualTo(MarketStatus.OPEN);
  }

  @Test
  @DisplayName("모르는 장 상태는 마감으로 보고, 둘 중 하나라도 장중이면 장중이다")
  void unknownStatusIsClosedAndAnyOpenIsOpen() {
    bodies.put("KOSPI", body("KOSPI", "5,937.66", "-74.78", "-1.24", "PREOPEN", "08:50:00"));

    assertThat(source().fetch().marketStatus()).isEqualTo(MarketStatus.CLOSED);

    bodies.put("KOSDAQ", body("KOSDAQ", "753.23", "3.10", "0.42", "OPEN", "09:00:01"));

    assertThat(source().fetch().marketStatus()).isEqualTo(MarketStatus.OPEN);
  }

  @Test
  @DisplayName("한 지수라도 2xx 밖이면 전체가 실패다")
  void failsWhenOneIndexFails() {
    statuses.put("KOSDAQ", 409);
    bodies.put("KOSDAQ", "{\"code\":\"StockConflict\"}");

    assertThatThrownBy(() -> source().fetch()).isInstanceOf(RuntimeException.class);
  }

  @Test
  @DisplayName("숫자 칸이 없거나 숫자가 아니면 실패다")
  void failsOnMissingOrMalformedNumber() {
    bodies.put("KOSPI", "{\"closePrice\":\"5,937.66\",\"fluctuationsRatio\":\"-1.24\"}");

    assertThatThrownBy(() -> source().fetch())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("compareToPreviousClosePrice");

    bodies.put("KOSPI", body("KOSPI", "--", "-74.78", "-1.24", "CLOSE", "16:15:00"));

    assertThatThrownBy(() -> source().fetch())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("closePrice");
  }

  @Test
  @DisplayName("원천이 응답하지 않으면 실패다")
  void failsWhenUnreachable() {
    KurumiMarketSource source = source();
    server.stop(0);

    assertThatThrownBy(source::fetch).isInstanceOf(RuntimeException.class);
  }

  private KurumiMarketSource source() {
    return new KurumiMarketSource(
        RestClient.create(),
        "http://127.0.0.1:" + server.getAddress().getPort(),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  /** 2026-10-29 실측 응답에서 읽지 않는 칸 몇 개를 남기고 줄인 본문. */
  private static String body(
      String code, String close, String change, String rate, String status, String seoulTime) {
    return """
        {"stockEndType":"index","itemCode":"%s","stockName":"지수","closePrice":"%s",\
        "compareToPreviousClosePrice":"%s",\
        "compareToPreviousPrice":{"code":"5","text":"하락","name":"FALLING"},\
        "fluctuationsRatio":"%s","marketStatus":"%s",\
        "localTradedAt":"2026-10-29T%s+09:00",\
        "stockExchangeType":{"code":"KS","zoneId":"Asia/Seoul"},"delayTime":0,"delayTimeName":"실시간",\
        "scriptChartTypes":["candleDay"]}"""
        .formatted(code, close, change, rate, status, seoulTime);
  }
}
