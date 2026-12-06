package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.guide_publication} — (작품, 통산 회차, 언어) 가이드를 마지막으로 게시한 시각. 사용자 웹 sitemap이 이 값을 그
 * 가이드 주소의 수정일로 쓴다.
 *
 * <p>쓰기는 블록 게시 하나뿐이고 덮어쓰기라, 엔티티로 고치지 않고 저장소의 UPSERT 한 문장으로만 쓴다. 엔티티는 그 표 모양을 적어 두는 자리다.
 */
@Entity
@Immutable
@Table(name = "guide_publication")
@IdClass(GuidePublicationId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidePublication {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 통산 회차 번호 — 게시본 저장소의 경계 키와 같다. */
  @Id
  @Column(name = "boundary_n")
  private Integer boundaryN;

  /** {@code ko}·{@code en}. */
  @Id
  @Column(name = "lang")
  private String lang;

  @Column(name = "published_at")
  private Instant publishedAt;
}
