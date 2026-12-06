package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.CurationItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.curation_item} 접근 — 쓰기는 엔티티(삽입 전용), 읽기는 네이티브 프로젝션.
 *
 * <p>삭제가 벌크 JPQL인 것은 실행 시점 때문이다. 저장이 «전량 삭제 후 재삽입»인데 영속성 컨텍스트의 지연 삭제는 INSERT 뒤로 밀려 유니크 제약(같은 섹션·같은
 * 작품)에 먼저 부딪힌다 — 벌크 문은 호출 즉시 DB에 닿아 순서가 문면대로 성립한다. 지운 행의 추천 이유 번역은 DB 회수 트리거가 함께 지운다(행 단위 트리거라 벌크
 * 삭제에도 발화한다).
 */
public interface CurationItemRepository extends JpaRepository<CurationItem, Long> {

  @Modifying
  @Query("delete from CurationItem i where i.sectionId = :sectionId")
  void deleteAllBySectionId(@Param("sectionId") Long sectionId);

  @Query("select i.animeId from CurationItem i where i.sectionId = :sectionId")
  List<Long> findAnimeIdsBySectionId(@Param("sectionId") Long sectionId);

  @Query("select count(i) from CurationItem i where i.sectionId = :sectionId")
  long countBySectionId(@Param("sectionId") Long sectionId);

  /**
   * 페이지 모수의 항목 축 — 작품 재료(표시명 폴백·커버 키·장르·총 회차·공개 여부)까지 한 줄에 싣는다.
   *
   * <p>표시명 폴백은 작품 검색(FDH-157 계열)과 같은 식이되 원천만 core {@code anime}의 제목 컬럼이다 — core 제목은 번역 행의 ko·en 두
   * 축뿐이라 폴백도 «한국어 → 영문 → 식별자» 세 칸이 된다. 커버는 저장 키 그대로 낸다 — base를 붙여 완성 URL을 만드는 것은 서비스 몫이다.
   */
  @Query(
      value =
          """
          SELECT i.section_id AS section_id,
                 i.anime_id AS anime_id,
                 i.display_order AS display_order,
                 rt.ko_text AS reason_ko,
                 rt.en_text AS reason_en,
                 COALESCE(NULLIF(TRIM(tt.ko_text), ''), NULLIF(TRIM(tt.en_text), ''),
                          a.id::text) AS display_title,
                 a.cover_asset_key AS cover_asset_key,
                 a.genre_code AS genre_code,
                 a.total_episodes AS total_episodes,
                 (a.publish_status = 'opened') AS opened
            FROM curation_item i
            JOIN anime a ON a.id = i.anime_id
            JOIN translation tt ON tt.id = a.title_translation_id
            LEFT JOIN translation rt ON rt.id = i.recommendation_reason_translation_id
           WHERE i.section_id IN (:sectionIds)
           ORDER BY i.section_id, i.display_order
          """,
      nativeQuery = true)
  List<ItemRow> findRowsBySectionIds(@Param("sectionIds") List<Long> sectionIds);

  /** 페이지 모수의 항목 한 줄. */
  interface ItemRow {
    long getSectionId();

    long getAnimeId();

    int getDisplayOrder();

    String getReasonKo();

    String getReasonEn();

    String getDisplayTitle();

    String getCoverAssetKey();

    String getGenreCode();

    Integer getTotalEpisodes();

    boolean getOpened();
  }
}
