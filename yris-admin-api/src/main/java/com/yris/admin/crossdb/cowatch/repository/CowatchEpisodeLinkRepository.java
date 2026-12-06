package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.cowatch_episode_link} 접근(SPEC-FDH-409-admin §5.1). 읽기·판정은 이 표만 본다 — 옛 넷플릭스 칸은
 * 두 곳 쓰기 동안 쓰기만 한다(LD-2).
 *
 * <p>지운 회차의 링크 행은 회차를 지울 때 함께 지운다(ARCH §4). 조회는 그래도 지우지 않은 회차만 본다.
 */
public interface CowatchEpisodeLinkRepository extends JpaRepository<CowatchEpisodeLink, Long> {

  /** 작품 하나의 지우지 않은 회차 링크 전부(두 OTT). */
  @Query(
      """
      select l from CowatchEpisodeLink l, CowatchEpisode e
       where e.id = l.cowatchEpisodeId and e.cowatchTitleId = :titleId and e.deletedAt is null
       order by e.cumulativeNumber, l.provider
      """)
  List<CowatchEpisodeLink> findLiveByTitleId(@Param("titleId") long titleId);

  /** 회차 여러 개의 링크(두 OTT). 편성·봇 검사가 쓴다. */
  @Query("select l from CowatchEpisodeLink l where l.cowatchEpisodeId in :episodeIds")
  List<CowatchEpisodeLink> findByEpisodeIds(@Param("episodeIds") Collection<Long> episodeIds);

  /** 지우지 않은 <strong>다른</strong> 같이보기 작품이 쓰는 그 OTT 영상 코드. */
  @Query(
      """
      select l.videoId from CowatchEpisodeLink l, CowatchEpisode e
       where e.id = l.cowatchEpisodeId and e.deletedAt is null and e.cowatchTitleId <> :titleId
         and l.provider = :provider and l.videoId in :videoIds
      """)
  List<String> findVideoIdsUsedByOtherTitles(
      @Param("titleId") long titleId,
      @Param("provider") Provider provider,
      @Param("videoIds") Collection<String> videoIds);

  /** 목록의 OTT별 링크 수를 한 쿼리로 모은다 — 지우지 않은 회차 중 그 OTT 링크 행의 코드가 있는 수(§3.3). */
  @Query(
      """
      select e.cowatchTitleId as cowatchTitleId, l.provider as provider,
             count(l.videoId) as linkCount
        from CowatchEpisodeLink l, CowatchEpisode e
       where e.id = l.cowatchEpisodeId and e.deletedAt is null
       group by e.cowatchTitleId, l.provider
      """)
  List<LinkCount> countLiveByTitleAndProvider();

  /** 회차들의 링크 행을 두 OTT 모두 지운다 — 작품 삭제·직접 추가 회차 지우기(§5.6). */
  @Modifying(flushAutomatically = true)
  @Query("delete from CowatchEpisodeLink l where l.cowatchEpisodeId in :episodeIds")
  int deleteByEpisodeIds(@Param("episodeIds") Collection<Long> episodeIds);

  /** 작품 하나 × OTT 하나의 링크 수. */
  interface LinkCount {

    long getCowatchTitleId();

    Provider getProvider();

    long getLinkCount();
  }
}
