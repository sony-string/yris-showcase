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
 * {@code yris_core.inquiry} — 접수된 문의. 어드민은 <strong>만들지 않고 처리 상태만</strong> 쓴다.
 *
 * <p>행을 세우는 것은 접수 경로(core-api)이고, 이 서버가 고치는 칸은 상태·담당자·스탬프·종결 메모 넷뿐이다. 나머지 열에 {@code updatable =
 * false}를 거는 것이 그 경계를 코드로 적는 방법이다 — 빠뜨리면 더티 체킹이 접수 내용을 함께 UPDATE 문에 실어 보낸다.
 *
 * <p>담당자는 한 번 찍히면 바뀌지 않는다. 종결자 열이 따로 없어 담당자 이름이 곧 처리 기록이고, 그래서 다른 어드민의 종결을 막는 것이 표시 규칙이 아니라 이 엔티티의
 * 불변식이다.
 */
@Entity
@Table(name = "inquiry")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Inquiry {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "category_id", updatable = false)
  private Long categoryId;

  /** {@code member}·{@code visitor} — 계정 연결이 끊겨도 회원 문의였음은 남는다. */
  @Column(name = "submitter_type", updatable = false)
  private String submitterType;

  /** 회원 문의가 접수 당시 쓴 이메일 행. 계정 파기로 그 행이 사라지면 DB 가 이 값을 NULL 로 만든다. */
  @Column(name = "user_email_id", updatable = false)
  private Long userEmailId;

  @Column(name = "status", nullable = false)
  private InquiryStatus status;

  @Column(name = "title", updatable = false)
  private String title;

  @Column(name = "content", updatable = false)
  private String content;

  @Column(name = "requested_anime_title", updatable = false)
  private String requestedAnimeTitle;

  @Column(name = "episode_id", updatable = false)
  private Long episodeId;

  /** 신고 대상 목차 항목 — 어휘의 소유자가 파이프라인이라 닫힌 열거로 읽지 않는다. */
  @Column(name = "block_type", updatable = false)
  private String blockType;

  @Column(name = "report_type", updatable = false)
  private String reportType;

  @Column(name = "report_lang", updatable = false)
  private String reportLang;

  /** {@code yris_admin.admin_account.id} 논리 참조 — 논리 DB 가 달라 FK 가 없다. */
  @Column(name = "assignee_admin_id")
  private String assigneeAdminId;

  @Column(name = "in_progress_at")
  private Instant inProgressAt;

  @Column(name = "closed_at")
  private Instant closedAt;

  @Column(name = "closing_note")
  private String closingNote;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at")
  private Instant updatedAt;

  /**
   * 처리 시작 — 수행자가 담당자가 되고 그 자리가 이후 바뀌지 않는다.
   *
   * <p>전이 가능 여부(현재 상태·수행자)는 호출부가 잠근 행에서 이미 판정했다. 여기서 다시 보지 않는 것은 판정 자리를 둘로 만들지 않기 위해서다.
   */
  public void startProgress(String adminId, Instant now) {
    this.status = InquiryStatus.IN_PROGRESS;
    this.assigneeAdminId = adminId;
    this.inProgressAt = now;
    this.updatedAt = now;
  }

  /** 종결 — 답변 완료와 답변 불필요가 같은 경로다. 메모는 선택이라 {@code null}일 수 있다. */
  public void close(InquiryStatus status, String note, Instant now) {
    this.status = status;
    this.closedAt = now;
    this.closingNote = note;
    this.updatedAt = now;
  }

  public boolean isAssignedTo(String adminId) {
    return assigneeAdminId != null && assigneeAdminId.equals(adminId);
  }
}
