package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.CurationSection;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.curation_section} 접근 — 쓰기는 엔티티, 페이지 모수 읽기는 네이티브 프로젝션.
 *
 * <p>모수 조회가 네이티브인 이유는 형제 조회들과 같다 — 게시 여부(행 존재)·번역 해소·정렬을 SQL 한 벌이 끝내고, 화면 규칙(게시 순 → 보관 최근 저장순)이 쿼리
 * 문면에 그대로 남는다.
 */
public interface CurationSectionRepository extends JpaRepository<CurationSection, Long> {

  /**
   * 페이지 모수 행의 SELECT 문면 — 목록 조회와 단건(생성 응답 재료) 조회가 같은 상수를 문다.
   *
   * <p>상수로 빼 둔 것은 <strong>같은 문면이 두 자리에서 쓰이기 때문</strong>이다. 여덟 컬럼·조인 셋이 한쪽에서만 고쳐지면 목록의 섹션과 생성 응답의
   * 섹션이 다른 모양이 된다({@code EpisodeRepository}의 건수 질의 공유와 같은 규율).
   */
  String PAGE_ROW_SELECT =
      """
      SELECT s.id AS section_id,
             s.slug AS slug,
             t.ko_text AS title_ko,
             t.en_text AS title_en,
             st.ko_text AS subtitle_ko,
             st.en_text AS subtitle_en,
             p.display_order AS published_order,
             s.updated_at AS updated_at
        FROM curation_section s
        JOIN translation t ON t.id = s.title_translation_id
        LEFT JOIN translation st ON st.id = s.section_subtitle_translation_id
        LEFT JOIN curation_published p ON p.section_id = s.id
      """;

  /**
   * 페이지 모수의 섹션 축 — 항목은 {@link CurationItemRepository#findRowsBySectionIds(List)}가 따로 낸다.
   *
   * <p>정렬: 게시 중이 게시 순서대로 먼저, 보관이 최근 저장순으로 뒤에. 동률(같은 순간 저장)은 식별자로 눌러 페이지가 흔들리지 않게 한다.
   *
   * <p>거르기 둘은 선택이다 — {@code status}는 게시 여부, {@code queryPattern}은 제목(ko)·슬러그 대소문자 무시 부분일치. 캐스트를
   * 명시하는 것은 null 파라미터의 타입을 드라이버가 못 정하기 때문이다(형제 계약 함수 호출과 같은 관용구).
   */
  @Query(
      value =
          PAGE_ROW_SELECT
              + """
              WHERE (CAST(:status AS text) IS NULL
                     OR (CAST(:status AS text) = 'published' AND p.section_id IS NOT NULL)
                     OR (CAST(:status AS text) = 'archived' AND p.section_id IS NULL))
                AND (CAST(:queryPattern AS text) IS NULL
                     OR LOWER(COALESCE(t.ko_text, '')) LIKE CAST(:queryPattern AS text) ESCAPE '\\'
                     OR LOWER(s.slug) LIKE CAST(:queryPattern AS text) ESCAPE '\\')
              ORDER BY (p.display_order IS NULL), p.display_order, s.updated_at DESC, s.id
              """,
      nativeQuery = true)
  List<SectionRow> findPageRows(
      @Param("status") String status, @Param("queryPattern") String queryPattern);

  /** 섹션 하나의 페이지 모수 행 — 생성 응답(본문째 200)의 재료다. 문면은 {@link #PAGE_ROW_SELECT}를 그대로 문다. */
  @Query(value = PAGE_ROW_SELECT + "WHERE s.id = :sectionId", nativeQuery = true)
  Optional<SectionRow> findPageRowBySectionId(@Param("sectionId") Long sectionId);

  /**
   * 섹션 행을 잠그고 읽는다 — 저장·삭제의 진입점.
   *
   * <p>같은 섹션의 동시 저장이 잠금 없이 겹치면 뒤 저장이 앞 저장의 항목 행을 못 본 채 «전량 삭제 후 재삽입»을 돌려 순서 유니크 충돌(500)이나 유령 항목이
   * 생긴다 — 행 잠금이 같은 섹션의 쓰기를 직렬화한다. 다른 섹션끼리는 서로 막지 않는다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select s from CurationSection s where s.id = :sectionId")
  Optional<CurationSection> findByIdForUpdate(@Param("sectionId") Long sectionId);

  boolean existsBySlug(String slug);

  boolean existsBySlugAndIdNot(String slug, Long id);

  /** 페이지 모수의 섹션 한 줄. 별칭이 snake_case인 것은 인터페이스 프로젝션 매칭 규약이다. */
  interface SectionRow {
    long getSectionId();

    String getSlug();

    String getTitleKo();

    String getTitleEn();

    String getSubtitleKo();

    String getSubtitleEn();

    Integer getPublishedOrder();

    Instant getUpdatedAt();
  }
}
