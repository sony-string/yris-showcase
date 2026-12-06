package com.yris.core.progress.repository;

import com.yris.core.progress.entity.GuideRecentView;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 최근 조회 축 저장소.
 *
 * <p>진행도와 저장소가 갈라져 있는 것이 축 독립(D-40 · FR-8)의 코드 경계다 — 어느 쪽 메서드도 다른 축의 테이블을 건드리지 않는다. 문장 형태와 근거는
 * {@link GuideProgressRepository}와 같다.
 */
public interface GuideRecentViewRepository extends JpaRepository<GuideRecentView, Long> {

  List<GuideRecentView> findAllByUserIdAndEpisodeIdIn(Long userId, Collection<Long> episodeIds);

  /** 작품별 최신 이벤트 행의 id — 이어보기 landing·1그룹 정렬의 파생 기준(§6 D-8). */
  @Query(
      value =
          """
          select event_id from (
            select grv.id as event_id,
                   row_number() over (
                     partition by s.anime_id order by grv.created_at desc, grv.id desc) as rn
              from guide_recent_view grv
              join episode e on e.id = grv.episode_id
              join season s on s.id = e.season_id
             where grv.user_id = :userId
          ) latest
           where rn = 1
          """,
      nativeQuery = true)
  List<Long> findLatestEventIdPerAnime(@Param("userId") Long userId);
}
