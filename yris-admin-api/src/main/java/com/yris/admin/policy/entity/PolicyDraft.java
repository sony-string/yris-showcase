package com.yris.admin.policy.entity;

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
 * {@code yris_admin.policy_draft} — 정책의 작성 중 버전 하나(SD-7).
 *
 * <p><strong>상태를 저장하지 않는다.</strong> 닫힘 칸이 비어 있으면 작성 중이고, 시행 중·지난 버전은 core 의 번호로 정한다(ARCH §4).
 *
 * <p><strong>저장·닫기는 엔티티 갱신이 아니라 조건부 UPDATE({@code PolicyDraftRepository})다.</strong> 닫기는 두 번 실행해도
 * 결과가 같아야 하고(§5.2), 저장은 읽은 뒤 다른 요청이 닫은 행을 다시 열면 안 된다 — 더티 체킹은 읽을 때의 닫힘 칸까지 통째로 되써서 시행된 작성본을 되살린다.
 *
 * <p>{@code policyId}는 {@code yris_core.policy.id} 논리 참조다. 연관으로 두지 않는다 — 다른 DB 의 행이다.
 */
@Entity
@Table(name = "policy_draft")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyDraft {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "policy_id", nullable = false, updatable = false)
  private Long policyId;

  @Column(name = "version", nullable = false, updatable = false)
  private int version;

  /** 한국어 본문. 비어 있으면 null — 빈 문자열을 저장하지 않는다. */
  @Column(name = "body_ko")
  private String bodyKo;

  @Column(name = "body_en")
  private String bodyEn;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /** 마지막 저장 시각. */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "closed_at")
  private Instant closedAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "close_reason")
  private PolicyDraftCloseReason closeReason;

  private PolicyDraft(long policyId, int version, String bodyKo, String bodyEn, Instant now) {
    this.policyId = policyId;
    this.version = version;
    this.bodyKo = bodyKo;
    this.bodyEn = bodyEn;
    this.createdAt = now;
    this.updatedAt = now;
  }

  /**
   * 새 작성 중 버전.
   *
   * @param version core 의 그 정책 최대 번호 + 1
   * @param bodyKo 시행 중 버전의 한국어 본문 복사본 — 시행 중이 없으면 null
   * @param bodyEn 시행 중 버전의 영어 본문 복사본 — 시행 중이 없으면 null
   */
  public static PolicyDraft open(
      long policyId, int version, String bodyKo, String bodyEn, Instant now) {
    return new PolicyDraft(policyId, version, bodyKo, bodyEn, now);
  }
}
