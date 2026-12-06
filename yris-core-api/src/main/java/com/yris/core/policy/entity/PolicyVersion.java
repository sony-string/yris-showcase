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
 * 정책 버전 (ARCH §4 ⑥).
 *
 * <p>최신 버전 = {@code publishedAt}이 현재 이전인 행 중 최대 {@code version} — 미래 발행분(예약)은 최신이 아니다. 이 판정이 재동의
 * 게이트의 기준이며 캐시를 타지 않는다(§6 D-3).
 */
@Entity
@Table(name = "policy_version")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyVersion {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "policy_id", nullable = false)
  private Policy policy;

  @Column(nullable = false)
  private int version;

  @Column(nullable = false)
  private Instant publishedAt;

  private PolicyVersion(Policy policy, int version, Instant publishedAt) {
    this.policy = policy;
    this.version = version;
    this.publishedAt = publishedAt;
  }

  public static PolicyVersion of(Policy policy, int version, Instant publishedAt) {
    return new PolicyVersion(policy, version, publishedAt);
  }
}
