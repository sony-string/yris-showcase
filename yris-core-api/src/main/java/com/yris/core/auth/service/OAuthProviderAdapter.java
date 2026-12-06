package com.yris.core.auth.service;

import com.yris.core.common.AuthProvider;
import java.net.URI;

/**
 * provider별 어댑터 — 3종 공통 설계, 1차 Google만 활성 (auth.md 출시 단계화).
 *
 * <p>3차에 카카오·네이버를 붙일 때 추가되는 것은 이 인터페이스의 구현 빈과 설정뿐이다 — 라우팅·콜백 처리·티켓·토큰 경로는 손대지 않는다.
 */
public interface OAuthProviderAdapter {

  AuthProvider provider();

  /** 인가 화면 URL — {@code state}는 CSRF 방어용이며 전 provider 공통 필수다(auth.md). */
  URI authorizationUri(String state);

  /**
   * 코드 교환 + 프로필 조회를 한 번에.
   *
   * <p>두 단계를 갈라 두지 않는 것은 중간 산출물(provider access token)을 어댑터 밖으로 내보내지 않기 위해서다 — 저장하지 않는다는
   * 규칙(auth.md)이 호출부의 절제가 아니라 구조로 지켜진다.
   *
   * @throws RuntimeException 교환·조회 실패 — 호출부는 원인을 구분하지 않고 {@code /?auth=error}로 착지시킨다
   */
  OAuthProfile fetchProfile(String code);
}
