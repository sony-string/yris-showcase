package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 작품 메타 뷰 조회 — <strong>작품 대표 행만</strong> 본다.
 *
 * <p>뷰에는 대표 행과 회차 행이 함께 살고 회차 행에도 같은 {@code anime_id}가 반복해 실린다. 조건 없이 읽으면 {@code @Id} 유일성 가정이 깨져 1차
 * 캐시가 서로 다른 행을 한 식별자 아래로 합치므로, <strong>모든 조회가 대표 행 조건을 건다</strong>. 조건 없는 조회를 열지 않으려고 {@code
 * JpaRepository}가 아니라 {@code Repository} 마커를 상속한다.
 *
 * <p>표시명이 필요한 조회는 이 리포지토리가 아니라 {@link ContractViewSql#DISPLAY_TITLE_EXPRESSION}을 심은 네이티브 쿼리로 간다 —
 * 조립식이 여러 벌이 되지 않게 하려면 그 식이 SQL 한 자리에 있어야 한다. 이 리포지토리는 매핑이 실제로 서는지 확인하는 자리이자, 제목 축을 행 단위로 볼 필요가 있는
 * 후속 조회의 진입점이다.
 */
public interface AnimeMetaViewRepository extends Repository<AnimeMetaView, Long> {

  /** 작품 대표 행 하나. 제목 축이 아직 하나도 수집되지 않은 작품도 대표 행 자체는 존재한다. */
  Optional<AnimeMetaView> findByAnimeIdAndEpisodeOrdinalIsNull(long animeId);

  /** 작품 대표 행 전량 — {@code anime_id}가 유일하다고 말할 수 있는 유일한 범위다. */
  List<AnimeMetaView> findByEpisodeOrdinalIsNull();

  /**
   * 한 작품의 <strong>회차 행</strong> 전량 — 통산 회차 오름차순, 쪽 나누기 없음.
   *
   * <p>엔티티가 아니라 프로젝션으로 받는 것이 이 조회의 핵심이다. 회차 행은 작품 하나에 여럿이고 대표 행과 {@code anime_id}를 나눠 가지므로 위 엔티티
   * 조회로는 표현할 수 없다 — 프로젝션은 <strong>영속성 컨텍스트에 앉지 않아</strong> 식별자 가정 자체가 필요 없다. 복합
   * 식별자({@code @IdClass})로 엔티티를 하나 더 세우는 길도 있으나, 그러면 같은 계약 뷰에 엔티티가 두 벌 서고 «회차 행만 읽는다»는 조건을 매 조회가
   * 스스로 지켜야 한다.
   *
   * <p>SQL이 아니라 <strong>JPQL</strong>이다. 프로젝션이 뷰가 아니라 매핑을 지나므로, 컬럼이 개명되면 네이티브 SQL처럼 실행 시점이 아니라
   * {@link com.yris.admin.crossdb.guidegen.entity.AnimeMetaView} 매핑 한 곳에서 드러난다.
   *
   * <p>작품 축 컬럼(제목 4축·미확보 여부)은 싣지 않는다. 회차 행에도 같은 값이 반복해 실리지만 그것은 회차의 사실이 아니라 작품의 사실이라, 회차 수만큼 같은 값을
   * 나르면 잔량을 세는 쪽이 그것을 회차의 값으로 오해한다.
   */
  @Query(
      """
      SELECT m.episodeOrdinal AS episodeOrdinal,
             m.episodeTitleEn AS episodeTitleEn,
             m.episodeTitleEnProvenance AS episodeTitleEnProvenance,
             m.episodeTitleKo AS episodeTitleKo,
             m.episodeTitleKoProvenance AS episodeTitleKoProvenance
        FROM AnimeMetaView m
       WHERE m.animeId = :animeId
         AND m.episodeOrdinal IS NOT NULL
       ORDER BY m.episodeOrdinal
      """)
  List<EpisodeMetaRow> findEpisodeRows(@Param("animeId") long animeId);

  /**
   * 회차 메타 한 줄 — 별칭이 곧 계약이다.
   *
   * <p>{@code snake_case} 별칭 규칙과 값의 정본은 {@link RegisteredAnimeViewRepository.RegisteredAnimeRow}
   * 참조.
   */
  interface EpisodeMetaRow {

    /** 통산 회차 번호 — 회차 행에서는 비지 않는다. */
    int getEpisodeOrdinal();

    /** 수집된 영어 회차 제목. {@code null}이면 미확보다. */
    String getEpisodeTitleEn();

    /** 영어 제목의 수집 방식. 값과 함께 서거나 함께 빈다. */
    String getEpisodeTitleEnProvenance();

    /** 수집된 한국어 회차 제목. {@code null}이면 미확보이며 수기 입력 대상이다. */
    String getEpisodeTitleKo();

    /** 한국어 제목의 수집 방식. */
    String getEpisodeTitleKoProvenance();
  }
}
