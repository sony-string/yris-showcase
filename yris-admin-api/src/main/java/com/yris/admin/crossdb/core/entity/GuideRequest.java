package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.guide_request} — 사용자 웹의 가이드 준비 중 작품에 들어온 요청 한 건. 어드민은 읽기만 한다.
 *
 * <p>회원 칸과 방문자 칸 중 정확히 하나만 채워진다(표의 검사 제약이 강제한다). 행을 넣고 지우는 것은 core-api이고, 취소는 행 삭제라 남아 있는 행이 곧 살아
 * 있는 요청이다.
 */
@Entity
@Immutable
@Table(name = "guide_request")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuideRequest {

  @Id private Long id;

  @Column(name = "anime_id")
  private Long animeId;

  /** 회원 요청이면 계정 식별자, 비회원 요청이면 {@code null}. */
  @Column(name = "user_id")
  private Long userId;

  /** 비회원 요청이면 브라우저 방문자 번호, 회원 요청이면 {@code null}. */
  @Column(name = "visitor_id")
  private UUID visitorId;

  @Column(name = "created_at")
  private Instant createdAt;
}
