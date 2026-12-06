package com.yris.core.inquiry.entity;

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
 * 접수된 문의 한 건.
 *
 * <p>이 슬라이스는 <b>생성만</b> 한다 — 담당자 배정·상태 전환·종결은 어드민 서버 몫이라 그 컬럼들을 채우는 메서드가 여기 없다. 상태는 접수 시점의 {@code
 * received} 하나뿐이고, 상태별 스탬프 불변식은 DB CHECK 가 받친다.
 *
 * <p>제출자 종류가 컬럼인 이유는 이메일 행 연결이 <b>끊길 수 있기</b> 때문이다: 계정이 파기되면 {@code userEmailId}가 NULL 이 되지만 그 문의가
 * 회원 문의였다는 사실은 남아야 한다.
 *
 * <p>이메일 행·회차를 연관이 아니라 id 로 들고 있는 것은 도메인 경계 때문이다 — 다른 도메인의 엔티티를 이 도메인이 직접 참조하지 않는다.
 */
@Entity
@Table(name = "inquiry")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Inquiry {

  /** 접수 직후의 상태. 그다음 전이는 어드민 서버가 만든다. */
  public static final String STATUS_RECEIVED = "received";

  public static final String SUBMITTER_MEMBER = "member";
  public static final String SUBMITTER_VISITOR = "visitor";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "category_id", nullable = false)
  private InquiryCategory category;

  @Column(name = "submitter_type", nullable = false, length = 16)
  private String submitterType;

  @Column(name = "user_email_id")
  private Long userEmailId;

  @Column(nullable = false, length = 20)
  private String status;

  @Column(length = 200)
  private String title;

  @Column(length = 2000)
  private String content;

  @Column(name = "requested_anime_title", length = 200)
  private String requestedAnimeTitle;

  @Column(name = "episode_id")
  private Long episodeId;

  @Column(name = "block_type", length = 32)
  private String blockType;

  @Column(name = "report_type", length = 32)
  private String reportType;

  @Column(name = "report_lang", length = 8)
  private String reportLang;

  @Column(name = "assignee_admin_id", length = 64)
  private String assigneeAdminId;

  @Column(name = "in_progress_at")
  private Instant inProgressAt;

  @Column(name = "closed_at")
  private Instant closedAt;

  @Column(name = "closing_note", length = 500)
  private String closingNote;

  /** 행 생성 시각. 원천은 DB {@code DEFAULT now()}다 — INSERT 에 실으면 DEFAULT 가 발화하지 못한다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /** 마지막 처리 시각. INSERT 시점 값은 DB DEFAULT 가 채우고 갱신은 쓰기 주체(어드민)가 진다. */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;

  private Inquiry(InquiryCategory category, String submitterType, Long userEmailId, Body body) {
    this.category = category;
    this.submitterType = submitterType;
    this.userEmailId = userEmailId;
    this.status = STATUS_RECEIVED;
    this.title = body.title();
    this.content = body.content();
    this.requestedAnimeTitle = body.requestedAnimeTitle();
    this.episodeId = body.episodeId();
    this.blockType = body.blockType();
    this.reportType = body.reportType();
    this.reportLang = body.reportLang();
  }

  /** 회원 접수 — 회신처는 접수 당시의 이메일 행이다. */
  public static Inquiry member(InquiryCategory category, Long userEmailId, Body body) {
    return new Inquiry(category, SUBMITTER_MEMBER, userEmailId, body);
  }

  /** 비회원 접수 — 이메일 행을 가리키지 않는다. 회신 이메일은 {@link VisitorEmail} 이 따로 든다. */
  public static Inquiry visitor(InquiryCategory category, Body body) {
    return new Inquiry(category, SUBMITTER_VISITOR, null, body);
  }

  public boolean isReport() {
    return reportType != null;
  }

  /**
   * 폼 종류마다 채워지는 칸이 다른 본문 — 카테고리가 정하지 않는 칸은 비어 있다.
   *
   * <p>한 record 로 묶은 것은 생성자 인자 수 때문만이 아니다: 어느 칸이 채워지는지는 폼 정의가 정하고 그 판정은 접수 경로가 이미 끝냈으므로, 엔티티는 받은
   * 묶음을 그대로 담기만 한다.
   */
  public record Body(
      String title,
      String content,
      String requestedAnimeTitle,
      Long episodeId,
      String blockType,
      String reportType,
      String reportLang) {}
}
