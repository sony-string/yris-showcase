package com.yris.core.progress.repository;

import com.yris.core.progress.entity.GuideProgress;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 진행도 축 저장소 — 쓰기는 <b>표준 INSERT</b>({@code save}), 읽기는 파생 조회다(§6 D-9).
 *
 * <p>upsert가 없다: 누적 이벤트 로그라 갱신할 기존 행이 없다. 동일 이벤트 재삽입은 {@code UNIQUE (user_id, episode_id,
 * created_at)}이 막고, 서비스가 그 위반을 <b>무시</b>로 흡수한다(멱등 — {@code DuplicateEvents}).
 */
public interface GuideProgressRepository extends JpaRepository<GuideProgress, Long> {

  /** 병합의 중복 이벤트 사전 대조용 — 스냅샷이 건드리는 회차의 기존 이벤트만 읽는다. */
  List<GuideProgress> findAllByUserIdAndEpisodeIdIn(Long userId, Collection<Long> episodeIds);

  /**
   * 작품별 <b>최신 이벤트 행의 id</b> — 현재 진행도 파생의 1단계 (ARCH §4 · SPEC §5).
   *
   * <p>윈도우 함수로 작품별 1건만 남긴다. 값이 아니라 <b>id만</b> 뽑는 이유는 타입 때문이다: 네이티브 조회의 {@code timestamptz} 매핑은
   * 엔진·드라이버마다 갈리는데, id로 좁힌 뒤 JPA로 엔티티를 읽으면 시각 변환이 전부 매핑 계층 한 곳을 지난다.
   *
   * <p>작품 그룹핑에 {@code episode→season} 조인이 필요해 이 문장만 작품 축 테이블을 읽는다 — 읽기 전용이고 스키마 소유를 선점하지 않는다는
   * 원칙({@link AnimeCatalogRepository})은 그대로다.
   *
   * <p>정렬 2차 키가 {@code id}인 것은 결정성 때문이다 — 같은 시각의 이벤트가 둘이면 작품별 1건이라는 보장이 깨진다.
   */
  @Query(
      value =
          """
          select event_id from (
            select gp.id as event_id,
                   row_number() over (
                     partition by s.anime_id order by gp.created_at desc, gp.id desc) as rn
              from guide_progress gp
              join episode e on e.id = gp.episode_id
              join season s on s.id = e.season_id
             where gp.user_id = :userId
          ) latest
           where rn = 1
          """,
      nativeQuery = true)
  List<Long> findLatestEventIdPerAnime(@Param("userId") Long userId);
}
