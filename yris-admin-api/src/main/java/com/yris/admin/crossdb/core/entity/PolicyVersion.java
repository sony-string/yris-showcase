package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.policy_version} — 시행된 정책 버전 하나. 스키마 소유자는 core-api 다.
 *
 * <p>어드민은 이 행을 «지금 시행»에서만 만들고 고치지 않는다(SD-1). 시행 중은 시행 시각이 지난 버전 중 번호 최대다 — 이 표에 상태 칸은 없다(ARCH §4).
 *
 * <p>정책은 연관이 아니라 {@code policyId} 칸으로 둔다 — 트랜잭션 밖 지연 로딩이 생기지 않는다(SPEC §3.4).
 */
@Entity
@Table(name = "policy_version")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyVersion {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "policy_id", nullable = false, updatable = false)
  private Long policyId;

  @Column(name = "version", nullable = false, updatable = false)
  private int version;

  @Column(name = "published_at", nullable = false, updatable = false)
  private Instant publishedAt;

  private PolicyVersion(long policyId, int version, Instant publishedAt) {
    this.policyId = policyId;
    this.version = version;
    this.publishedAt = publishedAt;
  }

  /** 지금 시행되는 버전. 시행 시각은 어드민의 {@code Clock} 값이다(SPEC §6). */
  public static PolicyVersion publishedAt(long policyId, int version, Instant publishedAt) {
    return new PolicyVersion(policyId, version, publishedAt);
  }
}
