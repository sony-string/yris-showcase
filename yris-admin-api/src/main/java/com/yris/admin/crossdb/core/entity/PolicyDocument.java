package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.policy_document} — 버전·언어별 본문 1행. 스키마 소유자는 core-api 다.
 *
 * <p>어드민은 시행 때 한·영 2행을 만들고 그 뒤로 고치지 않는다 — 시행된 본문은 잠긴다(SD-1). 수정 메서드가 없는 것이 그 계약이다.
 *
 * <p>본문 칸 이름은 {@code value}다(core 스키마 그대로).
 */
@Entity
@Table(name = "policy_document")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyDocument {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "policy_version_id", nullable = false, updatable = false)
  private Long policyVersionId;

  @Enumerated(EnumType.STRING)
  @Column(name = "lang", nullable = false, updatable = false, length = 2)
  private PolicyLanguage language;

  @Column(name = "value", nullable = false, updatable = false)
  private String body;

  @Column(name = "updated_at", nullable = false, updatable = false)
  private Instant updatedAt;

  private PolicyDocument(
      long policyVersionId, PolicyLanguage language, String body, Instant updatedAt) {
    this.policyVersionId = policyVersionId;
    this.language = language;
    this.body = body;
    this.updatedAt = updatedAt;
  }

  /** 시행되는 버전의 한 언어 본문. */
  public static PolicyDocument of(
      long policyVersionId, PolicyLanguage language, String body, Instant updatedAt) {
    return new PolicyDocument(policyVersionId, language, body, updatedAt);
  }
}
