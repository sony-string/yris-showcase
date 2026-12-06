package com.yris.core.curation.entity;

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
 * 메인에 세로로 쌓이는 큐레이션 섹션 한 행 — <strong>데이터만 담는다</strong>.
 *
 * <p>조회 키는 {@link #slug}다 — 응답에 {@code id}를 노출하지 않는다.
 *
 * <p><strong>게시 상태도 세로 순서도 여기 없다.</strong> 둘 다 정책이고, 정책은 {@code curation_published}가 진다 — 그 테이블에 행이
 * 있으면 게시, 없으면 미게시다. 그래서 이 엔티티만으로는 섹션이 메인에 서는지 알 수 없고, 알 필요도 없다.
 */
@Entity
@Getter
@Table(name = "curation_section")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationSection {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "slug")
  private String slug;

  /** 섹션 제목 번역 포인터. 게시 i18n 완전성 불변식의 <strong>유일한</strong> 적용 대상이다. */
  @Column(name = "title_translation_id")
  private Long titleTranslationId;

  /** 부제 번역 포인터. 미저작이 정상이라 nullable이고, 결손은 섹션 제외가 아니라 헤더 1줄 degrade다. */
  @Column(name = "section_subtitle_translation_id")
  private Long sectionSubtitleTranslationId;

  /**
   * 저작 생성 시각. 원천은 DB의 {@code DEFAULT now()}다 — {@code insertable = false}가 아니면 Hibernate가 INSERT에
   * 컬럼을 실으면서 NULL을 보내 {@code NOT NULL} 위반으로 터진다. {@link CurationPublished}의 같은 컬럼과 한 규약이다.
   */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /**
   * 마지막 저작 저장 시각 — 어드민 보관 목록 「최근 저장순」 정렬의 축이다. INSERT 시점 값은 DB DEFAULT가 채우고 갱신은 쓰기 주체(어드민 서버의 저장
   * 경로)가 진다. core-api는 이 테이블을 읽기만 하므로 그 경로가 여기엔 없다.
   */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;
}
