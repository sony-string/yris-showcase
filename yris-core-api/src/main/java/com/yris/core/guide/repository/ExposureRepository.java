package com.yris.core.guide.repository;

import com.yris.core.guide.entity.AnimeBlockLayout;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 노출 구성 조회 — 서빙이 «무엇을 어떤 순서로 세울지»를 얻는 유일한 통로 (SPEC-FDH-145-serving §3.2).
 *
 * <p><strong>쓰기 메서드가 없다.</strong> {@code JpaRepository}가 아니라 좁은 {@link Repository}를 상속하므로 저장·삭제
 * 메서드가 애초에 존재하지 않는다 — 이 표들의 쓰기 주체는 어드민이고, 실수로 쓰는 코드는 컴파일되지 않는다.
 *
 * <p><strong>층 하나당 메서드 하나, 둘뿐이다.</strong> 어느 층을 읽을지는 이 리포지토리가 아니라 호출자가 고른다 — 회차 층을 먼저 읽고 결과가 비어 있을
 * 때만 작품 층을 읽는다. 그래서 안 쓸 층에는 질의가 아예 나가지 않는다.
 *
 * <p><strong>돌려주는 것은 자리 순으로 정렬된 블록 종류뿐이다.</strong> 자리 번호 자체는 응답에 실리지 않고(순서는 배열 순서로 표현한다) 서빙이 그 값으로
 * 하는 일도 정렬 하나라, 목록의 순서에 이미 담긴 정보를 한 번 더 나르지 않는다.
 */
public interface ExposureRepository extends Repository<AnimeBlockLayout, Long> {

  /**
   * 그 회차에 반영된 회차 예외 구성.
   *
   * @return 자리 순 블록 종류. 비어 있는 것은 <strong>두 가지</strong>다 — 그 회차가 상속 중이거나, 구성 행은 있는데 항목이 0개거나. 둘은
   *     사용자에게 나가는 결과가 정반대라({@link #existsEpisodeLayer} 참고) 이 목록만으로 층을 정하면 안 된다
   */
  @Query(
      """
      select item.blockType
        from EpisodeBlockOverride ovr
        join EpisodeBlockOverrideItem item on item.overrideId = ovr.id
       where ovr.episodeId = :episodeId
       order by item.displayOrder
      """)
  List<String> findEpisodeLayer(@Param("episodeId") long episodeId);

  /**
   * 그 작품에 반영된 기본 구성.
   *
   * @return 자리 순 블록 종류. 비어 있으면 그 작품에 반영된 구성이 없거나 항목이 0개다
   */
  @Query(
      """
      select item.blockType
        from AnimeBlockLayout layout
        join AnimeBlockLayoutItem item on item.layoutId = layout.id
       where layout.animeId = :animeId
       order by item.displayOrder
      """)
  List<String> findAnimeLayer(@Param("animeId") long animeId);

  /**
   * 그 회차에 구성 «행»이 있는가 — 항목 수와 무관하다.
   *
   * <p>층 선택의 기준이 이것이다. 항목이 0개인 회차 구성은 「이 회차엔 아무 블록도 세우지 않는다」이지 「작품 기본을 따른다」가 아니므로, 항목 목록이 비었다는 것만으로
   * 작품 층으로 내려가면 어드민이 내리기로 한 블록이 되살아난다.
   */
  @Query("select count(ovr) > 0 from EpisodeBlockOverride ovr where ovr.episodeId = :episodeId")
  boolean existsEpisodeLayer(@Param("episodeId") long episodeId);
}
