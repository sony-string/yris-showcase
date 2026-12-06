package com.yris.admin.audit.entity;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code yris_admin.admin_audit_log} — 어드민 조작 감사 이벤트 한 줄. append-only라 수정 메서드가 없다.
 *
 * <p>«누가 무엇을 어떻게 했다»를 의미 단위로 남긴다 — HTTP 원문이 아니다. 대상 참조는 FK 없는 논리 참조이고, 이름 스냅샷({@code targetLabel})이
 * 대상의 삭제·개명 뒤에도 사람이 읽을 표지를 남긴다.
 *
 * <p>이 슬라이스(큐레이션)가 첫 소비자다 — 후속 어드민 조작 스토리는 {@code AuditRecorder} 호출 한 줄로 같은 표에 확장한다.
 */
@Entity
@Table(name = "admin_audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAuditLog {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "actor_name", nullable = false, updatable = false)
  private String actorName;

  /** 조작 동사 — {@code section.create}·{@code release.apply} 식의 «대상.행위» 두 마디. */
  @Column(name = "action", nullable = false, updatable = false)
  private String action;

  @Column(name = "target_type", nullable = false, updatable = false)
  private String targetType;

  @Column(name = "target_id", updatable = false)
  private Long targetId;

  /** 조작 시점 대상 이름 스냅샷. 대상에 이름이 없는 조작(게시 구성 반영)은 고정 문구다. */
  @Column(name = "target_label", updatable = false)
  private String targetLabel;

  /** 조작 요지 — JSON 객체 문자열. 생성은 핵심 필드, 수정은 바뀐 필드의 from→to. */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "detail", updatable = false)
  private String detail;

  /** 원천이 DB다(DEFAULT now()) — 받아만 온다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  private AdminAuditLog(
      String actorName,
      String action,
      String targetType,
      Long targetId,
      String targetLabel,
      String detail) {
    this.actorName = actorName;
    this.action = action;
    this.targetType = targetType;
    this.targetId = targetId;
    this.targetLabel = targetLabel;
    this.detail = detail;
  }

  /** 이벤트 한 줄. 시각은 DB가 찍는다. */
  public static AdminAuditLog event(
      String actorName,
      String action,
      String targetType,
      Long targetId,
      String targetLabel,
      String detail) {
    return new AdminAuditLog(actorName, action, targetType, targetId, targetLabel, detail);
  }
}
