package com.yris.core.auth.service;

import com.yris.core.common.AuthProvider;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OAuth provider 설정 (auth.md 유저 인증 — 소셜 로그인).
 *
 * <p>provider를 맵으로 두는 것은 3종 공통 설계 때문이다 — 1차엔 {@code GOOGLE} 항목만 채우고, 카카오·네이버(3차)는 설정 추가와 어댑터 빈 하나로
 * 붙는다. 활성 여부의 정본은 설정이 아니라 {@link AuthProvider#isActive()}다.
 *
 * @param webBaseUrl FE 착지 오리진 — 콜백 3분기의 302 목적지
 * @param providers provider별 엔드포인트·클라이언트 자격 증명
 */
@ConfigurationProperties(prefix = "yris.auth.oauth")
public record OAuthProperties(String webBaseUrl, Map<AuthProvider, Provider> providers) {

  /**
   * @param clientId provider 콘솔에서 발급한 값
   * @param clientSecret FE에 내려가지 않는다 — 코드 교환이 백엔드 경유인 이유다(auth.md)
   * @param redirectUri <b>콘솔 등록값과 문자 단위로 같아야 한다</b>(auth.md ⚠️)
   * @param scope 이름·이메일·프로필 사진만 받는 최소 스코프(C-4 최소 수집)
   */
  public record Provider(
      String clientId,
      String clientSecret,
      String redirectUri,
      String authorizationUri,
      String tokenUri,
      String userInfoUri,
      String scope) {}

  public Provider provider(AuthProvider provider) {
    Provider configured = providers == null ? null : providers.get(provider);
    if (configured == null) {
      throw new IllegalStateException("OAuth 설정이 없는 provider입니다: " + provider);
    }
    return configured;
  }
}
