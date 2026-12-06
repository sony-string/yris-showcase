package com.yris.core.event.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.IndexQuote;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.MarketStatus;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 시장 지수 원천 — 네이버 금융 모바일의 지수 주소({@value #INDEX_PATH})를 지수마다 한 번씩 읽는다.
 *
 * <p>원천 응답에서 읽는 칸(2026-10-29 실측):
 *
 * <ul>
 *   <li>{@code closePrice} → {@code value}. 장중엔 현재가, 마감 뒤엔 종가다. {@code "5,937.66"}처럼 쉼표가 든 글자다
 *   <li>{@code compareToPreviousClosePrice} → {@code change}. 내리면 {@code "-74.78"}, 오르면 부호 없이
 *       {@code "16,000"}
 *   <li>{@code fluctuationsRatio} → {@code changeRate}. 퍼센트 숫자 글자({@code "-1.24"})
 *   <li>{@code marketStatus} → {@code OPEN}이면 장중, 그 밖({@code CLOSE} 등)은 마감. 두 지수 중 하나라도 장중이면 장중이다
 *   <li>{@code localTradedAt} → {@code asOf}. 서울 시각({@code 2026-10-29T16:15:00+09:00})을 UTC로 바꾸고, 두
 *       지수 중 늦은 쪽을 쓴다. 없거나 읽을 수 없으면 읽은 시각이다
 * </ul>
 *
 * <p><b>두 지수는 한 벌로 다룬다.</b> 하나라도 읽지 못하면(연결·시간 초과·2xx 밖 상태·숫자 칸 없음·숫자 아님) 전체를 실패로 던진다. 한쪽만 새 값인 응답은
 * 기준 시각·장 상태가 어느 지수의 것인지 흐려지고, 화면은 늘 두 지수를 함께 그린다. 실패 뒤의 대처(마지막 값·503)는 {@link
 * KurumiMarketService}가 정한다.
 *
 * <p>외부 연동은 service가 직접 쓴다는 구조 규칙(backend-module §3)에 따라 service 패키지에 둔다. 클라이언트는 {@code
 * WebPageTemplate}과 같은 결로 이 클래스가 짧은 제한 시간을 걸어 직접 만든다.
 */
@Component
public class KurumiMarketSource {

  /** 지수 하나의 경로 — {@code {code}}에 {@link #CODES}가 들어간다. */
  static final String INDEX_PATH = "/api/index/{code}/basic";

  /** 응답의 지수 순서 — 화면이 이 순서를 그대로 그린다. */
  static final List<String> CODES = List.of("KOSPI", "KOSDAQ");

  static final String OPEN = "OPEN";

  private final RestClient restClient;
  private final String baseUrl;
  private final Clock clock;

  @Autowired
  public KurumiMarketSource(KurumiMarketProperties properties, Clock clock) {
    this(
        RestClient.builder().requestFactory(requestFactory(properties.timeout())).build(),
        properties.baseUrl(),
        clock);
  }

  KurumiMarketSource(RestClient restClient, String baseUrl, Clock clock) {
    this.restClient = restClient;
    this.baseUrl = baseUrl;
    this.clock = clock;
  }

  /**
   * 두 지수를 읽는다.
   *
   * @throws RuntimeException 하나라도 읽지 못하면
   */
  public KurumiMarketResult fetch() {
    Instant fetchedAt = clock.instant();
    List<IndexBasic> bodies = CODES.stream().map(this::read).toList();
    return toResult(bodies, fetchedAt);
  }

  private IndexBasic read(String code) {
    IndexBasic body =
        restClient
            .get()
            .uri(baseUrl + INDEX_PATH, code)
            .accept(MediaType.APPLICATION_JSON)
            .retrieve()
            .body(IndexBasic.class);
    if (body == null) {
      throw new IllegalStateException("시장 지수 원천 응답이 비었습니다: code=" + code);
    }
    return new IndexBasic(
        code,
        body.closePrice(),
        body.compareToPreviousClosePrice(),
        body.fluctuationsRatio(),
        body.marketStatus(),
        body.localTradedAt());
  }

  /** 원천 응답 둘(코스피·코스닥 순서)을 한 벌로 바꾼다. 숫자 칸이 없거나 숫자가 아니면 던진다. */
  static KurumiMarketResult toResult(List<IndexBasic> bodies, Instant fetchedAt) {
    List<IndexQuote> indices =
        bodies.stream()
            .map(
                body ->
                    new IndexQuote(
                        body.itemCode(),
                        number(body.itemCode(), "closePrice", body.closePrice()),
                        number(
                            body.itemCode(),
                            "compareToPreviousClosePrice",
                            body.compareToPreviousClosePrice()),
                        number(body.itemCode(), "fluctuationsRatio", body.fluctuationsRatio())))
            .toList();
    MarketStatus status =
        bodies.stream().anyMatch(body -> isOpen(body.marketStatus()))
            ? MarketStatus.OPEN
            : MarketStatus.CLOSED;
    Instant asOf =
        bodies.stream()
            .map(body -> tradedAt(body.localTradedAt()))
            .filter(Objects::nonNull)
            .max(Instant::compareTo)
            .orElse(fetchedAt);
    return new KurumiMarketResult(indices, status, asOf);
  }

  /** 쉼표 든 숫자 글자({@code "5,937.66"}·{@code "-74.78"}·{@code "+1.08"})를 숫자로 읽는다. */
  static BigDecimal number(String code, String field, String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalStateException("시장 지수 원천에 " + field + " 칸이 없습니다: code=" + code);
    }
    try {
      return new BigDecimal(raw.replace(",", "").trim());
    } catch (NumberFormatException notNumber) {
      throw new IllegalStateException(
          "시장 지수 원천의 " + field + " 칸이 숫자가 아닙니다: code=" + code + " value=" + raw, notNumber);
    }
  }

  static boolean isOpen(String marketStatus) {
    return marketStatus != null && OPEN.equalsIgnoreCase(marketStatus.trim());
  }

  /** 원천의 기준 시각 — 없거나 읽을 수 없으면 null(읽은 시각으로 물러선다). */
  static Instant tradedAt(String localTradedAt) {
    if (localTradedAt == null || localTradedAt.isBlank()) {
      return null;
    }
    try {
      return OffsetDateTime.parse(localTradedAt.trim()).toInstant();
    } catch (DateTimeParseException unreadable) {
      return null;
    }
  }

  private static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
    factory.setReadTimeout(timeout);
    return factory;
  }

  /** 원천 응답에서 읽는 칸만. {@code itemCode}는 응답 값이 아니라 요청한 지수 코드로 채운다. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record IndexBasic(
      String itemCode,
      String closePrice,
      String compareToPreviousClosePrice,
      String fluctuationsRatio,
      String marketStatus,
      String localTradedAt) {}
}
