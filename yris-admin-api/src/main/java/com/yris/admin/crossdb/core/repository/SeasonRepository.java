package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Season;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.season} 접근 — 메타 게시가 없던 시즌을 세우고, 회차를 걸 부모를 찾는다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다. 시즌 행을 <strong>지우는</strong> 주체는 어드민이
 * 아니고(회차 축을 소유하는 쪽의 일이다), 조건 없는 전량 조회도 열 이유가 없다 — 이 표를 보는 질문은 언제나 «이 작품의»로 시작한다.
 *
 * <p>기존 행을 UPDATE하는 메서드도 두지 않는다. 재실행은 없던 시즌만 INSERT한다(ARCH-FDH-146 §4.3 불변식 6). 시작 번호 저장은 조회해 온
 * 엔티티의 메서드가 지고 더티 체킹이 실어 나른다(SPEC-FDH-371-api).
 */
public interface SeasonRepository extends Repository<Season, Long> {

  /**
   * 그 작품의 시즌 전량 — 시즌 번호 오름차순.
   *
   * <p>메타 게시가 «어느 시즌이 이미 서 있는가»를 여기서 읽는다. 전량인 것은 판정이 집합 차집합이기 때문이다: 수집분 시즌 집합에서 이 목록을 빼면 세울 것이 나온다.
   * 작품 하나의 시즌 수는 많아야 수십이라 쪽을 나누지 않는다.
   */
  List<Season> findByAnimeIdOrderBySeasonNumber(long animeId);

  /**
   * 시즌 하나를 세운다.
   *
   * <p>{@code UNIQUE(anime_id, season_number)}가 동시 실행의 방어선이다 — 두 요청이 같은 시즌을 세우려 하면 한쪽이 제약에 걸려 통째로
   * 롤백된다(D-6 · D-9). 락도 버전 컬럼도 두지 않는 근거가 그 제약이다.
   */
  Season save(Season season);

  /** 그 작품의 그 시즌 — 시작 번호 저장이 대상을 집는 경로다. 비어 있으면 {@code season-not-found}다. */
  Optional<Season> findByAnimeIdAndSeasonNumber(long animeId, int seasonNumber);

  /**
   * 시즌 표시 번호 표 — 시즌마다 시작 번호와 그 시즌 회차의 세 번호(통산·시즌 안·표시).
   *
   * <p><strong>표시 번호 식은 여기 하나다</strong>(ARCH-FDH-371 D-2 — core-api 회차 목록 SQL과 같은 식). 화면은 받은 값을 적기만
   * 한다.
   *
   * <p>회차를 {@code LEFT JOIN}으로 붙인다. 회차가 없는 시즌도 한 줄은 나와야 시즌이 목록에서 빠지지 않는다 — 그 줄의 회차 칸은 셋 다 {@code
   * null}이다. 회차 노출 상태는 보지 않는다(어드민은 가린 회차도 본다).
   *
   * @param seasonNumber 시즌 필터. {@code null}이면 전 시즌이다
   */
  @Query(
      """
      select s.seasonNumber                             as seasonNumber,
             s.displayStartNumber                       as displayStartNumber,
             e.absoluteNumber                           as absoluteNumber,
             e.episodeNumber                            as episodeNumber,
             e.episodeNumber - 1 + s.displayStartNumber as displayEpisodeNumber
        from Season s
        left join Episode e on e.seasonId = s.id
       where s.animeId = :animeId
         and (:seasonNumber is null or s.seasonNumber = :seasonNumber)
       order by s.seasonNumber, e.episodeNumber
      """)
  List<SeasonDisplayRow> findDisplayRows(
      @Param("animeId") long animeId, @Param("seasonNumber") Integer seasonNumber);

  /** 시즌 표시 번호 표 한 줄 — 시즌 하나 × 회차 하나. 회차가 없는 시즌은 회차 칸이 {@code null}인 한 줄이다. */
  interface SeasonDisplayRow {

    int getSeasonNumber();

    int getDisplayStartNumber();

    /** 작품 통산 회차 번호. */
    Integer getAbsoluteNumber();

    /** 시즌 안 번호 — 주소·진행도가 쓰는 식별 축이다. */
    Integer getEpisodeNumber();

    /** 사용자에게 적는 번호 — 표기에만 쓴다. */
    Integer getDisplayEpisodeNumber();
  }
}
