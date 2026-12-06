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
 * {@code yris_core.curation_section} — 메인 큐레이션 섹션. 어드민이 이 표의 쓰기 주체다(FDH-147).
 *
 * <p><strong>게시 여부는 이 표에 없다.</strong> 게시 = {@code curation_published}에 행이 존재하는 것이고, 이 표는 저작
 * 내용(슬러그·제목·부제 포인터)만 든다 — 편집 모델이 단층이라 저장이 곧 반영이다.
 *
 * <p>제목·부제는 {@link Anime}의 제목과 같은 방식으로 <em>식별자</em>로 가리킨다(fresh-mint 1:1). 다만 작품 등록과 달리 큐레이션은 저작
 * 텍스트의 소유자가 어드민이라, 가리키는 번역 행의 내용을 어드민이 직접 쓰고 고친다.
 *
 * @see CurationPublished
 */
@Entity
@Table(name = "curation_section")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationSection {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 조회·캐시 키의 유일 원천. 게시 중에는 바꿀 수 없다 — 그 가드는 service가 진다. */
  @Column(name = "slug", nullable = false)
  private String slug;

  /** 제목 번역 행 포인터. 행 자체는 만들 때 한 번 정해지고, 이후 갱신은 그 행의 내용에 일어난다. */
  @Column(name = "title_translation_id", nullable = false, updatable = false)
  private Long titleTranslationId;

  /**
   * 부제 번역 행 포인터. 부제는 미저작이 정상이라 nullable이다.
   *
   * <p>포인터를 비우면 DB의 회수 트리거가 옛 번역 행을 지운다 — 고아 정리를 앱이 하지 않는다.
   */
  @Column(name = "section_subtitle_translation_id")
  private Long sectionSubtitleTranslationId;

  /** 원천이 DB다(DEFAULT now()) — 받아만 온다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /** 마지막 저작 저장 시각 — 보관 섹션 정렬 축. 갱신은 쓰기 주체(이 서버) 몫이라 저장 경로가 매번 찍는다. */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  private CurationSection(String slug, Long titleTranslationId, Instant now) {
    this.slug = slug;
    this.titleTranslationId = titleTranslationId;
    this.updatedAt = now;
  }

  /**
   * 보관 상태의 새 섹션. 게시 여부가 행 존재로 갈리므로 «보관»을 위해 따로 할 일이 없다 — {@code curation_published}에 행을 만들지 않는 것이 곧
   * 보관이다.
   *
   * @param titleTranslationId 같은 트랜잭션에서 방금 만든 제목 번역 행의 식별자
   */
  public static CurationSection archived(String slug, Long titleTranslationId, Instant now) {
    return new CurationSection(slug, titleTranslationId, now);
  }

  /** 슬러그를 바꾼다. 게시 중 변경 거절과 중복 검사는 호출부가 선행한다 — 여기는 값만 바꾼다. */
  public void rename(String slug) {
    this.slug = slug;
  }

  /** 부제 번역 행을 단다. 이미 있으면 갈아 끼우는 것이 아니라 내용 갱신이 맞다 — 호출부가 가른다. */
  public void attachSubtitle(Long subtitleTranslationId) {
    this.sectionSubtitleTranslationId = subtitleTranslationId;
  }

  /** 부제를 비운다. 옛 번역 행은 DB 회수 트리거가 지운다. */
  public void detachSubtitle() {
    this.sectionSubtitleTranslationId = null;
  }

  /** 저작 저장이 일어났다는 표시 — 보관 정렬이 이 값 위에 선다. */
  public void touch(Instant now) {
    this.updatedAt = now;
  }
}
