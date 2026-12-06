package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** 두 REST 공통 — 인증 헤더를 읽지 않고, 성공 응답에 캐시 헤더를 붙이지 않는다. */
class CowatchTitleRestIntegrationTest extends CatalogIntegrationTestSupport {

  private long title;

  @BeforeEach
  void seedOneTitle() {
    title = rows.title("장송의 프리렌", "Frieren").anime(3).insert();
    rows.episode(title, 1, 1).runtime(1_680).insert();
  }

  /**
   * 인증 헤더 다섯 — 이 서버 키로 서명했지만 만료된 토큰, 다른 키로 서명한 토큰, 토큰 모양이 아닌 값, Bearer가 아닌 방식, 그리고 유효한 토큰(읽지 않으니
   * 이것도 결과가 같다).
   */
  private static List<String> authorizations() {
    UUID user = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");
    String expired =
        TestTokens.sign(
            TestTokens.LOCAL_SECRET,
            TestTokens.accessClaims(user.toString(), Duration.ofMinutes(-5)).build());
    String forged =
        TestTokens.sign(
            "not-the-server-signing-secret-but-long-enough",
            TestTokens.accessClaims(user.toString(), Duration.ofMinutes(10)).build());
    return List.of(
        "Bearer " + expired,
        "Bearer " + forged,
        "Bearer forged.token.value",
        "Basic Zm9vOmJhcg==",
        "Bearer " + TestTokens.access(user));
  }

  private String uriOf(String endpoint) {
    return endpoint.equals("detail") ? "/v1/cowatch/titles/" + title : "/v1/cowatch/titles";
  }

  @ParameterizedTest(name = "#54 {0}")
  @ValueSource(strings = {"list", "detail"})
  @DisplayName("#54 — 헤더 없음·만료 토큰·위조 토큰 모두 200이고 본문이 같다")
  void ignoresAuthorization(String endpoint) {
    JsonNode anonymous = getOk(uriOf(endpoint));

    for (String authorization : authorizations()) {
      MvcTestResult result =
          mvc.get()
              .uri(uriOf(endpoint))
              .header(HttpHeaders.AUTHORIZATION, authorization)
              .exchange();
      assertThat(result).hasStatusOk();
      assertThat(body(result)).isEqualTo(anonymous);
    }
  }

  @ParameterizedTest(name = "#56 {0}")
  @ValueSource(strings = {"list", "detail"})
  @DisplayName("#56 — 성공 응답에 Cache-Control을 붙이지 않는다")
  void noCacheHeader(String endpoint) {
    MvcTestResult result = mvc.get().uri(uriOf(endpoint)).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).headers().doesNotContainHeader(HttpHeaders.CACHE_CONTROL);
  }
}
