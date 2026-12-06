package com.yris.cowatch.common.usage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 출처 판정 — 확장 스킴이면 extension, 웹 주소 목록과 정확히 같으면 web, Origin 없이 Sec-Fetch-Site가 none이면 extension, 그 밖은
 * null.
 */
class UsageClientsTest {

  private static final UsageClients PROD =
      UsageClients.of(
          new String[] {
            "https://yris.live", "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn"
          });

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      nullValues = "NULL",
      value = {
        "https://yris.live, web",
        "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn, extension",
        "chrome-extension://other, extension",
        "https://evil.example, NULL",
        "https://yris.live/, NULL",
        "null, NULL",
        "NULL, NULL"
      })
  @DisplayName("운영 목록으로 Origin을 판정한다")
  void classifies(String origin, String client) {
    assertThat(PROD.classify(origin)).isEqualTo(client);
  }

  @ParameterizedTest(name = "Origin {0} · Sec-Fetch-Site {1} → {2}")
  @CsvSource(
      nullValues = "NULL",
      value = {
        "NULL, none, extension",
        "NULL, same-site, NULL",
        "NULL, cross-site, NULL",
        "NULL, NULL, NULL",
        "https://yris.live, none, web",
        "https://evil.example, none, NULL"
      })
  @DisplayName("Origin이 없는 요청은 Sec-Fetch-Site가 none일 때만 확장으로 본다")
  void classifiesWithoutOrigin(String origin, String secFetchSite, String client) {
    assertThat(PROD.classify(origin, secFetchSite)).isEqualTo(client);
  }

  @Test
  @DisplayName("* 항목은 웹 주소 목록에서 빠진다")
  void wildcardIsNotWeb() {
    assertThat(UsageClients.of(new String[] {"*"}).classify("https://yris.live")).isNull();
    assertThat(
            UsageClients.of(new String[] {"https://*.yris.live"}).classify("https://a.yris.live"))
        .isNull();
  }

  @Test
  @DisplayName("로컬 기본값은 웹 개발 서버 주소를 web으로 본다")
  void localDefault() {
    assertThat(
            UsageClients.of(new String[] {"http://localhost:5173"})
                .classify("http://localhost:5173"))
        .isEqualTo("web");
  }
}
