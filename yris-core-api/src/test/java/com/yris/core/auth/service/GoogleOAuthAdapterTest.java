package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.AuthProvider;
import com.yris.core.testsupport.CapturedLogs;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Google userinfo의 이메일 인증 여부 수집 — 값이 있으면 그대로, 없으면 미인증과 경고다.
 *
 * <p>HTTP는 WebClient의 교환 함수를 바꿔 끼워 흉내 낸다. 서버를 띄우지 않아도 JSON 매핑(snake_case 항목명 포함)까지 실제 코덱을 탄다.
 */
class GoogleOAuthAdapterTest {

  private static final String SUB = "google-sub-1";
  private static final String EMAIL = "member@example.com";

  @Nested
  @DisplayName("인증 여부가 있을 때")
  class Present {

    @Test
    @DisplayName("인증됨을 그대로 옮긴다")
    void carriesVerified() {
      assertThat(adapterAnswering(",\"email_verified\":true").fetchProfile("code").emailVerified())
          .isTrue();
    }

    @Test
    @DisplayName("미인증을 그대로 옮기고 경고하지 않는다")
    void carriesUnverifiedWithoutWarning() {
      try (CapturedLogs logs = CapturedLogs.of(GoogleOAuthAdapter.class)) {
        OAuthProfile profile = adapterAnswering(",\"email_verified\":false").fetchProfile("code");

        assertThat(profile.emailVerified()).isFalse();
        assertThat(logs.warnings()).isEmpty();
      }
    }
  }

  @Nested
  @DisplayName("인증 여부가 없을 때")
  class Missing {

    @Test
    @DisplayName("미인증으로 두고 경고를 한 번 남긴다")
    void treatsAsUnverifiedWithWarning() {
      try (CapturedLogs logs = CapturedLogs.of(GoogleOAuthAdapter.class)) {
        OAuthProfile profile = adapterAnswering("").fetchProfile("code");

        assertThat(profile.emailVerified()).isFalse();
        assertThat(logs.warnings()).hasSize(1);
      }
    }

    @Test
    @DisplayName("경고에 이메일과 provider 식별자를 싣지 않는다")
    void warningCarriesNoPersonalData() {
      try (CapturedLogs logs = CapturedLogs.of(GoogleOAuthAdapter.class)) {
        adapterAnswering("").fetchProfile("code");

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .doesNotContain(EMAIL)
            .doesNotContain(SUB);
      }
    }
  }

  /** 토큰 교환은 늘 성공시키고, userinfo 본문 끝에 {@code extraJson}을 덧붙인다. */
  private static GoogleOAuthAdapter adapterAnswering(String extraJson) {
    String userInfo =
        "{\"sub\":\"%s\",\"name\":\"김영표\",\"email\":\"%s\",\"picture\":null%s}"
            .formatted(SUB, EMAIL, extraJson);
    WebClient webClient =
        WebClient.builder()
            .exchangeFunction(
                request ->
                    Mono.just(
                        json(
                            request.url().getPath().endsWith("/token")
                                ? "{\"access_token\":\"stub-access-token\"}"
                                : userInfo)))
            .build();
    return new GoogleOAuthAdapter(webClient, properties());
  }

  private static ClientResponse json(String body) {
    return ClientResponse.create(HttpStatus.OK)
        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
        .body(body)
        .build();
  }

  private static OAuthProperties properties() {
    return new OAuthProperties(
        "http://localhost:5173",
        Map.of(
            AuthProvider.GOOGLE,
            new OAuthProperties.Provider(
                "client-id",
                "client-secret",
                "http://localhost:8080/auth/oauth/google/callback",
                "https://accounts.example/auth",
                "https://oauth.example/token",
                "https://oauth.example/userinfo",
                "openid email profile")));
  }
}
