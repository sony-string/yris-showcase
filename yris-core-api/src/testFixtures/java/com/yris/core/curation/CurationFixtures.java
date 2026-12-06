package com.yris.core.curation;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 큐레이션 조회 테스트가 공유하는 픽스처 삽입 헬퍼.
 *
 * <p>큐레이션을 쓰는 주체는 어드민(FDH-56)이고 그것도 크로스 DB 직접 쓰기라, core-api에는 이 테이블들에 INSERT 하는 프로덕션 코드가 아예 없다. 그래서
 * 픽스처는 엔티티가 아니라 <strong>SQL로 직접</strong> 원본 행을 만든다 — 이 슬라이스가 검증하는 것은 쓰기 경로가 아니라 읽기 경로와 스키마 제약이다.
 *
 * <p>번역 행 생성 규약은 <strong>fresh-mint 1:1</strong>이다: "부모 필드 생성 트랜잭션 안에서 새로 INSERT해 즉시 그 컬럼에 넣는다. 기존
 * 번역 행 id를 골라 배정하는 코드 경로는 존재하지 않는다." 헬퍼도 그래서 재사용 시그니처를 제공하지 않는다 — 픽스처가 실제 저작 경로에 없는 형태를 만들면 감사 뷰·GC
 * 트리거 테스트가 검증하는 대상 자체가 어긋난다.
 */
public final class CurationFixtures {

  /**
   * 작품 축의 게시 상태. 2026-07-24 스키마 리뷰에서 {@code draft|published}를 이 값으로 개정했다.
   *
   * <p>섹션 축에는 대응하는 상수가 <strong>없다</strong> — 섹션의 게시는 컬럼 값이 아니라 {@code curation_published} 행의
   * 존재다(decisions.md D-71). 두 축의 게시 표현이 갈린다.
   */
  public static final String ANIME_OPENED = "opened";

  public static final String ANIME_CLOSED = "closed";

  private final JdbcTemplate jdbcTemplate;

  public CurationFixtures(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  /**
   * 번역 행 하나 = 번역 그룹 하나.
   *
   * <p>두 언어 컬럼 모두 NULL을 허용한다 — "draft 단계에서 ko만 먼저 쓰고 en을 나중에 채우는 저작 흐름을 열어 두기 위해서"다.
   */
  public long insertTranslation(String koText, String enText) {
    Long id =
        jdbcTemplate.queryForObject(
            "INSERT INTO translation (ko_text, en_text) VALUES (?, ?) RETURNING id",
            Long.class,
            koText,
            enText);
    return requireId(id, "translation");
  }

  /** 작품 한 행. 제목 번역 행은 호출자가 먼저 만들어 포인터로 넘긴다(기존 행 재사용 시그니처를 두지 않는다). */
  public long insertAnime(AnimeRow row) {
    Long id =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                               cover_asset_key, publish_status)
            VALUES (?, ?, ?, ?, ?)
            RETURNING id
            """,
            Long.class,
            row.titleTranslationId(),
            row.genreCode(),
            row.totalEpisodes(),
            row.coverAssetKey(),
            row.publishStatus());
    return requireId(id, "anime");
  }

  /**
   * 큐레이션 섹션 한 행. 이 호출만으로는 <strong>미게시</strong>다.
   *
   * <p>이 테이블에는 게시 상태도 순서도 없다(decisions.md D-71) — 데이터만 담는다. 게시하려면 {@link #publish(long, int)}로
   * {@code curation_published} 행을 따로 만든다. 미게시 섹션에 순서를 미리 잡아 두는 흐름은 지원하지 않으므로, 픽스처에도 "순서만 있고 게시는 안 된
   * 섹션"을 만들 수단이 없다.
   */
  public long insertSection(SectionRow row) {
    Long id =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO curation_section (slug, title_translation_id,
                                          section_subtitle_translation_id)
            VALUES (?, ?, ?)
            RETURNING id
            """,
            Long.class,
            row.slug(),
            row.titleTranslationId(),
            row.sectionSubtitleTranslationId());
    return requireId(id, "curation_section");
  }

  /**
   * 섹션을 게시한다 — {@code curation_published}에 행을 넣는 것이 곧 게시다.
   *
   * <p>철회는 이 행의 {@code DELETE}이고, 그러면 저작 텍스트·편성·{@code slug}는 전부 남는다(전역 D-15 7항의 물리 삭제 금지와 만나지 않는
   * 이유).
   *
   * @param displayOrder 메인 세로 순서 — 게시분 전체에서 유일해야 한다(DEFERRABLE UNIQUE)
   */
  public void publish(long sectionId, int displayOrder) {
    jdbcTemplate.update(
        "INSERT INTO curation_published (section_id, display_order) VALUES (?, ?)",
        sectionId,
        displayOrder);
  }

  /**
   * 게시된 섹션 하나를 통째로 세운다 — 대부분의 조회 테스트가 원하는 형태다.
   *
   * <p>{@code INSERT} 두 번이 한 헬퍼로 묶이지만 그 사실을 감추지 않는다: 순서 인자가 {@link SectionRow}가 아니라 이 메서드에 붙어 있는 것이
   * 곧 "순서는 섹션이 아니라 게시가 갖는다"는 표시다.
   */
  public long insertPublishedSection(SectionRow row, int displayOrder) {
    long sectionId = insertSection(row);
    publish(sectionId, displayOrder);
    return sectionId;
  }

  /**
   * 섹션-작품 편성 한 행.
   *
   * <p>이 행에는 게시 상태 컬럼이 없다 — 항목 노출은 <strong>섹션의 게시 행 존재</strong> ∧ 작품 {@code publish_status}에서 파생될 뿐
   * 자체 상태 머신을 갖지 않는다(D-71로 두 축의 표현이 갈렸다).
   */
  public long insertItem(ItemRow row) {
    Long id =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO curation_item (section_id, anime_id, display_order,
                                       recommendation_reason_translation_id)
            VALUES (?, ?, ?, ?)
            RETURNING id
            """,
            Long.class,
            row.sectionId(),
            row.animeId(),
            row.displayOrder(),
            row.recommendationReasonTranslationId());
    return requireId(id, "curation_item");
  }

  /**
   * 게시된 작품 하나를 통째로 세우고 그 id를 돌려준다.
   *
   * <p>대부분의 조회 테스트는 작품의 세부 컬럼이 아니라 "게시된 작품이 하나 있다"만 필요로 한다.
   */
  public long insertOpenedAnime(String koTitle, String enTitle) {
    return insertAnime(AnimeRow.opened(insertTranslation(koTitle, enTitle)));
  }

  private static long requireId(Long id, String table) {
    if (id == null) {
      throw new IllegalStateException("%s INSERT 가 id를 돌려주지 않았다".formatted(table));
    }
    return id;
  }

  /** {@code anime} 한 행. 제목은 인라인 컬럼이 아니라 번역 테이블을 가리키는 포인터다. */
  public record AnimeRow(
      long titleTranslationId,
      String publishStatus,
      String coverAssetKey,
      String genreCode,
      Integer totalEpisodes) {

    /** 조회에 잡히는 정상 작품. 커버 키만 기본값을 채우고 선택 필드는 비워 degrade 기본형이 되게 한다. */
    public static AnimeRow opened(long titleTranslationId) {
      return new AnimeRow(titleTranslationId, ANIME_OPENED, "covers/default.jpg", null, null);
    }

    /** 미게시 작품 제외 케이스의 입력 — 조회 결과에서 빠지는 것이 정상이다. */
    public static AnimeRow closed(long titleTranslationId) {
      return new AnimeRow(titleTranslationId, ANIME_CLOSED, "covers/default.jpg", null, null);
    }

    /** 커버 URL 조립(base + 키)을 단언하는 케이스에서만 키를 지정한다. */
    public AnimeRow withCoverAssetKey(String key) {
      return new AnimeRow(titleTranslationId, publishStatus, key, genreCode, totalEpisodes);
    }

    /** nullable 2개(장르·총 화수)를 채운다 — degrade의 반대편(값이 있을 때)을 찍는 용도. */
    public AnimeRow withOptionalFields(String genre, Integer episodes) {
      return new AnimeRow(titleTranslationId, publishStatus, coverAssetKey, genre, episodes);
    }
  }

  /**
   * {@code curation_section} 한 행. 부제 포인터는 nullable이다.
   *
   * <p>게시 상태도 순서도 이 레코드에 <strong>없다</strong> — 둘 다 {@code curation_published}가 갖는다(decisions.md
   * D-71). 그래서 이 레코드만으로 만든 섹션은 언제나 미게시다.
   */
  public record SectionRow(
      String slug, long titleTranslationId, Long sectionSubtitleTranslationId) {

    /** 부제 없는 기본형 — 필요한 케이스만 {@link #withSubtitle(Long)}으로 붙인다. */
    public static SectionRow of(String slug, long titleTranslationId) {
      return new SectionRow(slug, titleTranslationId, null);
    }

    /** 부제 포인터를 붙인다. 헤더 분기·언어 결손 degrade 케이스의 입력. */
    public SectionRow withSubtitle(Long subtitleTranslationId) {
      return new SectionRow(slug, titleTranslationId, subtitleTranslationId);
    }
  }

  /** {@code curation_item} 한 행. 추천 이유 포인터는 nullable이다. */
  public record ItemRow(
      long sectionId, long animeId, int displayOrder, Long recommendationReasonTranslationId) {

    /** 추천 이유가 없는 편성 — 미저작이 정상 케이스라 이쪽이 기본형이다. */
    public static ItemRow of(long sectionId, long animeId, int displayOrder) {
      return new ItemRow(sectionId, animeId, displayOrder, null);
    }

    /** 추천 이유 포인터를 붙인다. 값이 있을 때의 해소·collapse 반대편을 찍는 용도. */
    public ItemRow withRecommendationReason(Long reasonTranslationId) {
      return new ItemRow(sectionId, animeId, displayOrder, reasonTranslationId);
    }
  }
}
