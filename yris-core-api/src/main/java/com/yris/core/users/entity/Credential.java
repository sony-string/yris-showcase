package com.yris.core.users.entity;

import com.yris.core.common.AuthProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 소셜 자격 증명 — 계정 식별 정본 (ARCH §4 ②).
 *
 * <p>식별은 {@code (provider, providerUserId)} 쌍으로만 한다 — 같은 이메일이어도 provider가 다르면 다른 계정이다(이메일 병합 금지 —
 * auth.md 계정 통합).
 *
 * <p><b>자체 시각·상태 컬럼이 없다</b>(2026-07-25 개정 — §6 D-1): 수명도 활성 판정도 부모 {@link User}에 의존한다. 탈퇴 트랜잭션이
 * 세팅하는 것은 {@code users.deleted_at}뿐이고, 이 행은 부모와 함께 30일 후 파기된다(D-15 7항).
 *
 * <p>그래서 {@code (provider, provider_user_id)} <b>DB 유니크도 없다</b> — 탈퇴 행이 파기 전까지 남아 같은 쌍이 공존할 수 있기
 * 때문이다. 활성 계정의 유일성은 가입 확정 트랜잭션의 애플리케이션 검사가 지킨다({@code UserService.register}). 검사→INSERT 사이의 이론적 경합
 * 창은 데모 규모에서 수용한다(ARCH §7).
 */
@Entity
@Table(name = "credential")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Credential {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private AuthProvider provider;

  @Column(nullable = false)
  private String providerUserId;

  private Credential(User user, AuthProvider provider, String providerUserId) {
    this.user = user;
    this.provider = provider;
    this.providerUserId = providerUserId;
  }

  public static Credential issue(User user, AuthProvider provider, String providerUserId) {
    return new Credential(user, provider, providerUserId);
  }
}
