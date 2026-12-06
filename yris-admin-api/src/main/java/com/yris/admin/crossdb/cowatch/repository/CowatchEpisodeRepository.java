package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_cowatch.cowatch_episode} 접근. TMDB 회차 행은 작품과 함께만 지우고, 직접 추가한 회차만 혼자 지운다(SD-37). */
public interface CowatchEpisodeRepository extends JpaRepository<CowatchEpisode, Long> {

  @Query(
      """
      select e from CowatchEpisode e
       where e.cowatchTitleId = :titleId and e.deletedAt is null
       order by e.cumulativeNumber
      """)
  List<CowatchEpisode> findLiveByTitleId(@Param("titleId") long titleId);

  /** 지우지 않은 다른 같이보기 작품이 쓰는 우리 회차(SD-5). */
  @Query(
      """
      select e.episodeId as episodeId, e.cowatchTitleId as cowatchTitleId from CowatchEpisode e
       where e.deletedAt is null and e.cowatchTitleId <> :titleId
         and e.episodeId in :episodeIds
      """)
  List<EpisodeUse> findEpisodeUsesByOtherTitles(
      @Param("titleId") long titleId, @Param("episodeIds") Collection<Long> episodeIds);

  /**
   * 목록의 개수를 한 쿼리로 모은다(§3.3). 상태는 이 개수와 OTT별 링크 수({@code CowatchEpisodeLinkRepository})로 계산한다(LD-6).
   * 링크 수는 옛 칸이 아니라 링크 표에서 센다(SPEC-FDH-409-admin §5.4).
   */
  @Query(
      """
      select e.cowatchTitleId as cowatchTitleId,
             count(e) as episodeCount,
             count(e.runtimeSec) as runtimeCount,
             count(e.episodeId) as linkedCount
        from CowatchEpisode e
       where e.deletedAt is null
       group by e.cowatchTitleId
      """)
  List<EpisodeCounts> countLiveByTitle();

  /**
   * 연결 저장의 첫 단계 — 이 작품의 우리 회차 연결을 모두 비운다(§5.4).
   *
   * <p>맞바꾸기(1화 ↔ 2화)가 부분 유일 인덱스에 걸리지 않게 먼저 비우고 채운다. 벌크라 영속 컨텍스트를 비운다 — 뒤에서 다시 읽어야 한다.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update CowatchEpisode e set e.episodeId = null, e.updatedAt = :now
       where e.cowatchTitleId = :titleId and e.deletedAt is null and e.episodeId is not null
      """)
  int clearEpisodeLinks(@Param("titleId") long titleId, @Param("now") Instant now);

  /**
   * 번호를 다시 매기는 트랜잭션의 첫 문장(§5.4) — 같이보기 (시즌, 화)·통산 번호 유일 검사를 커밋까지 미룬다. 회차 둘이 번호를 맞바꾸는 중간 모양이 flush에
   * 실려도 걸리지 않는다. 겹침은 쓰기 전에 거른다.
   */
  @Modifying
  @Query(
      value =
          "SET CONSTRAINTS cowatch_episode_season_episode_key,"
              + " cowatch_episode_cumulative_number_key DEFERRED",
      nativeQuery = true)
  void deferNumberChecks();

  /** 다른 작품이 쓰는 우리 회차 한 줄. */
  interface EpisodeUse {

    long getEpisodeId();

    long getCowatchTitleId();
  }

  /** 작품 하나의 회차 개수 — 지우지 않은 회차 전부가 분모다(TMDB에서 빠진 회차 포함). */
  interface EpisodeCounts {

    long getCowatchTitleId();

    long getEpisodeCount();

    long getRuntimeCount();

    long getLinkedCount();
  }
}
