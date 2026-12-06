package com.yris.core.auth.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.yris.core.common.AuthProvider;
import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Google OAuth 어댑터 — 1차 마일스톤의 유일한 활성 provider (auth.md).
 *
 * <p>Authorization Code 플로를 <b>백엔드 경유</b>로 돈다: FE는 인가 화면으로만 가고, 코드 교환·프로필 조회는 여기서 한다 — {@code
 * client_secret}이 FE에 내려가지 않는다(auth.md).
 *
 * <p>계정 식별은 이메일이 아니라 {@code sub}(provider 식별자)로만 한다 — 3차에 카카오·네이버가 붙어도 규칙이 바뀌지 않게. 이메일 인증 여부는 응답의
 * {@code email_verified}를 그대로 옮긴다. Google 공식 문서가 {@code false}를 허용하므로 Google 계정 전부를 인증으로 간주하지 않는다.
 */
@Slf4j
@Component
public class GoogleOAuthAdapter implements OAuthProviderAdapter {

  private final WebClient webClient;
  private final OAuthProperties.Provider config;

  public GoogleOAuthAdapter(WebClient webClient, OAuthProperties properties) {
    this.webClient = webClient;
    this.config = properties.provider(AuthProvider.GOOGLE);
  }

  @Override
  public AuthProvider provider() {
    return AuthProvider.GOOGLE;
  }

  @Override
  public URI authorizationUri(String state) {
    return UriComponentsBuilder.fromUriString(config.authorizationUri())
        .queryParam("client_id", config.clientId())
        .queryParam("redirect_uri", config.redirectUri())
        .queryParam("response_type", "code")
        .queryParam("scope", config.scope())
        .queryParam("state", state)
        .build()
        .toUri();
  }

  @Override
  public OAuthProfile fetchProfile(String code) {
    String accessToken = exchangeCode(code);
    UserInfoResponse userInfo =
        webClient
            .get()
            .uri(config.userInfoUri())
            .headers(headers -> headers.setBearerAuth(accessToken))
            .retrieve()
            .bodyToMono(UserInfoResponse.class)
            .block();
    if (userInfo == null || userInfo.sub() == null) {
      throw new IllegalStateException("Google userinfo 응답에 식별자가 없습니다.");
    }
    return new OAuthProfile(
        userInfo.sub(),
        userInfo.name(),
        userInfo.email(),
        emailVerifiedOf(userInfo),
        userInfo.picture());
  }

  /**
   * 응답에 인증 여부가 없으면 미인증으로 두고 경고를 남긴다.
   *
   * <p>경고에 이메일도 provider 식별자도 싣지 않는다 — 로그도 저장이라 개인정보를 남기면 반출이다.
   */
  private boolean emailVerifiedOf(UserInfoResponse userInfo) {
    if (userInfo.emailVerified() == null) {
      log.warn("Google userinfo에 email_verified가 없어 미인증으로 둔다 — provider={}", provider());
      return false;
    }
    return userInfo.emailVerified();
  }

  private String exchangeCode(String code) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("code", code);
    form.add("client_id", config.clientId());
    form.add("client_secret", config.clientSecret());
    form.add("redirect_uri", config.redirectUri());
    form.add("grant_type", "authorization_code");

    TokenExchangeResponse response =
        webClient
            .post()
            .uri(config.tokenUri())
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(BodyInserters.fromFormData(form))
            .retrieve()
            .bodyToMono(TokenExchangeResponse.class)
            .block();
    if (response == null || response.accessToken() == null) {
      throw new IllegalStateException("Google 토큰 교환 응답에 access_token이 없습니다.");
    }
    return response.accessToken();
  }

  /** 토큰 엔드포인트 응답 — 필요한 것은 {@code access_token} 하나다(나머지는 저장하지 않는다). */
  record TokenExchangeResponse(@JsonProperty("access_token") String accessToken) {}

  /** userinfo 응답 — 식별자 + 프로필 3종 + 이메일 인증 여부. 그 밖의 항목은 요청하지도 읽지도 않는다(C-4 최소 수집). */
  record UserInfoResponse(
      String sub,
      String email,
      @JsonProperty("email_verified") Boolean emailVerified,
      String name,
      String picture) {}
}
