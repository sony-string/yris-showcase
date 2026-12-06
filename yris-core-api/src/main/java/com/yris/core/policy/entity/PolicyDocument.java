package com.yris.core.policy.entity;

import com.yris.core.common.Language;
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
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 정책 본문 (ARCH §4 ⑧ — 서버 저작·서빙 텍스트 전용, SD-9).
 *
 * <p>버전·언어별 1행이고 무배포 교체는 행 UPDATE다(1차 SQL 수동). 서빙은 메모리 캐시를 타지만 버전 판정은 타지 않는다(§6 D-3).
 */
@Entity
@Table(name = "policy_document")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyDocument {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "policy_version_id", nullable = false)
  private PolicyVersion policyVersion;

  // 컬럼명은 ARCH §4 그대로 lang이다.
  @Enumerated(EnumType.STRING)
  @Column(name = "lang", nullable = false, length = 2)
  private Language language;

  // 컬럼명은 ARCH §4 그대로 value다 — PostgreSQL에선 비예약어라 인용이 필요 없다.
  @Column(name = "value", nullable = false)
  private String body;

  @Column(nullable = false)
  private Instant updatedAt;

  private PolicyDocument(
      PolicyVersion policyVersion, Language language, String body, Instant updatedAt) {
    this.policyVersion = policyVersion;
    this.language = language;
    this.body = body;
    this.updatedAt = updatedAt;
  }

  public static PolicyDocument of(
      PolicyVersion policyVersion, Language language, String body, Instant updatedAt) {
    return new PolicyDocument(policyVersion, language, body, updatedAt);
  }
}
