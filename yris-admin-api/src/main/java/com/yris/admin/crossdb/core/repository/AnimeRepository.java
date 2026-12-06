package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_core.anime} 접근. 배선은 {@code CoreJpaConfig}가 준다(EMF·트랜잭션 매니저 모두 core 것). */
public interface AnimeRepository extends JpaRepository<Anime, Long> {

  /**
   * 작품 식별자 전량.
   *
   * <p>미완성 등록(작품 행은 있는데 등록 설정이 없는 것)을 세려면 두 논리 DB를 맞춰 봐야 하는데 한 쿼리로는 볼 수 없다 — 이쪽 목록을 등록 설정 뷰와 대조하는
   * 것이 그 조회의 절반이다({@code cross-database.md} §4-4 규칙 5 · SPEC §7 작업 10).
   *
   * <p>작품 15개 규모라 전량을 든다(ARCH §2). 규모가 커지면 여기가 먼저 바뀐다.
   */
  @Query("select a.id from Anime a")
  List<Long> findAllIds();

  /**
   * 주어진 작품들의 게시 상태와 커버 키 — 검색 제안이 미노출 배지와 포스터를 함께 그린다.
   *
   * <p>노출 여부와 커버는 파이프라인이 아니라 <strong>서빙 쪽 작품 축</strong>이 가진 사실이라 계약 뷰에 없다. 그래서 이 값이 필요한 조회는 논리 DB
   * 둘을 각각 읽어 합칠 수밖에 없다 — 한 쿼리로는 볼 수 없는 자리다.
   *
   * <p>목록 전체가 아니라 <strong>이미 좁혀진 식별자 집합</strong>만 묻는다. 검색은 제안 상한까지만 내려가므로 이 조회도 그만큼만 본다. 행이 없는 작품은
   * 결과에서 빠진다.
   */
  @Query(
      "select a.id as animeId, a.publishStatus as publishStatus, a.coverAssetKey as coverAssetKey"
          + " from Anime a where a.id in :animeIds")
  List<ExposureRow> findExposuresByIds(@Param("animeIds") Collection<Long> animeIds);

  /**
   * 작품 관리 목록의 커서 — 식별자가 {@code cursor}보다 작은 작품을 식별자 내림차순으로 {@code limit}개(SPEC-FDH-135-list-api
   * §2).
   *
   * <p>기본키 인덱스를 거꾸로 훑다 멈추므로 작품 수와 무관하게 한 묶음 비용이 같다. 커서가 식별자라 그 사이 등록이 있어도 다음 묶음이 밀리지 않는다.
   */
  @Query("select a.id from Anime a where a.id < :cursor order by a.id desc")
  List<Long> findIdsBelow(@Param("cursor") long cursor, Limit limit);

  /** {@link #findIdsBelow}를 검색이 모은 식별자 안으로 좁힌 것. 빈 집합은 부르는 쪽이 묻지 않는다. */
  @Query("select a.id from Anime a where a.id < :cursor and a.id in :animeIds order by a.id desc")
  List<Long> findIdsBelowAmong(
      @Param("cursor") long cursor, @Param("animeIds") Collection<Long> animeIds, Limit limit);

  /**
   * 주어진 작품들의 표시 제목 — 챗봇 기록 목록이 응답 직전에 묶음의 작품 id로 한 번 부른다(SPEC-FDH-356-admin-api §2, ARCH-FDH-356 §6
   * D-4).
   *
   * <p>표시 제목 식은 {@link CurationItemRepository#findRowsBySectionIds}와 같다 — 한국어 → 영문 → 작품 번호. 행이
   * 없는(지워진) 작품은 결과에서 빠진다. 빈 집합은 부르는 쪽이 묻지 않는다.
   */
  @Query(
      value =
          """
          SELECT a.id AS anime_id,
                 COALESCE(NULLIF(TRIM(t.ko_text), ''), NULLIF(TRIM(t.en_text), ''),
                          a.id::text) AS display_title
            FROM anime a
            JOIN translation t ON t.id = a.title_translation_id
           WHERE a.id IN (:animeIds)
          """,
      nativeQuery = true)
  List<DisplayTitleRow> findDisplayTitlesByIds(@Param("animeIds") Collection<Long> animeIds);

  /** 작품 하나의 표시 제목. */
  interface DisplayTitleRow {

    long getAnimeId();

    String getDisplayTitle();
  }

  /** 작품 한 줄의 서빙 쪽 노출 재료. */
  interface ExposureRow {

    Long getAnimeId();

    AnimePublishStatus getPublishStatus();

    /** 커버 저장 키. 커버가 없으면 {@code null}. */
    String getCoverAssetKey();
  }
}
