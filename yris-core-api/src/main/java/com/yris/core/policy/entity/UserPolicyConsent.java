package com.yris.core.policy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 동의 이력 (ARCH §4 ⑦ — FR-3).
 *
 * <p><b>append-only</b>다 — 수정·삭제 경로를 만들지 않는다(NFR-3). 그래서 상태 전이 메서드도, 수정용 팩토리도 없다. 저장소 쪽 강제는 {@code
 * UserPolicyConsentRepository}가 CRUD 전체를 상속하지 않는 것으로 건다.
 *
 * <p>기록하는 것은 <b>"누가 어떤 버전에 언제"</b>뿐이다 — 동의 당시 표시 언어는 담지 않는다(2026-07-25 개정 — ARCH §4 ⑦, 구 {@code
 * lang} 컬럼 폐지). 정책 본문은 버전에 매여 있고 언어는 그 버전의 번역일 뿐이라, 동의의 대상은 버전이지 언어가 아니다.
 *
 * <p>{@code userId}는 연관관계가 아니라 원시 식별자다 — {@code users} 도메인의 엔티티를 참조하면 도메인 크로스 참조 금지(ArchUnit 룰 5)를
 * 어긴다.
 */
@Entity
@Table(name = "user_policy_consent")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserPolicyConsent {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private Long userId;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "policy_version_id", nullable = false)
  private PolicyVersion policyVersion;

  @Column(nullable = false)
  private Instant agreedAt;

  private UserPolicyConsent(Long userId, PolicyVersion policyVersion, Instant agreedAt) {
    this.userId = userId;
    this.policyVersion = policyVersion;
    this.agreedAt = agreedAt;
  }

  public static UserPolicyConsent record(
      Long userId, PolicyVersion policyVersion, Instant agreedAt) {
    return new UserPolicyConsent(userId, policyVersion, agreedAt);
  }
}
