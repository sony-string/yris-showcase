package com.yris.core.common;

import java.util.Locale;
import java.util.Optional;

/**
 * 소셜 로그인 provider — {@code (provider, provider_user_id)} 쌍이 계정 식별 정본이다(이메일 병합 금지 — auth.md 계정 통합).
 *
 * <p>3종 공통 설계이되 1차 활성은 GOOGLE 하나다(auth.md 출시 단계화 — 카카오·네이버는 3차). 활성 여부를 enum이 들고 있어 라우팅 분기가
 * provider 목록을 따로 관리하지 않는다.
 *
 * <p><b>auth가 아니라 common에 있는 이유</b>: {@code users} 도메인의 {@code credential} 엔티티가 이 값을 컬럼으로 갖는다. auth
 * 패키지에 두면 {@code users.entity}가 타 도메인을 참조하게 되어 ArchUnit 룰 5에 걸린다.
 */
public enum AuthProvider {
  GOOGLE(true),
  KAKAO(false),
  NAVER(false);

  private final boolean active;

  AuthProvider(boolean active) {
    this.active = active;
  }

  /** 경로 변수(`/auth/oauth/{provider}`)에서 받은 문자열을 해석한다. 대상 밖 값이면 비어 있는 Optional이다. */
  public static Optional<AuthProvider> from(String code) {
    if (code == null || code.isBlank()) {
      return Optional.empty();
    }
    return switch (code.toLowerCase(Locale.ROOT)) {
      case "google" -> Optional.of(GOOGLE);
      case "kakao" -> Optional.of(KAKAO);
      case "naver" -> Optional.of(NAVER);
      default -> Optional.empty();
    };
  }

  /** URL·API 경계 표기(소문자). DB에는 {@code name()}(대문자)이 들어간다. */
  public String code() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** 1차 마일스톤에서 실제로 열려 있는 provider인지. */
  public boolean isActive() {
    return active;
  }
}
