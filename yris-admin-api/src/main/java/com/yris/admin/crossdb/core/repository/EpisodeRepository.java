package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.entity.Episode;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.episode} 접근 — 어드민 회차 목록과 회차 실존 확인.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다. <strong>회차 축을 지우는</strong> 주체는 어드민이
 * 아니므로 {@code delete}가 열릴 이유가 없고, 조건 없는 전량 조회도 마찬가지다.
 *
 * <p>메타 게시(FDH-183)가 {@link #save(Episode)} 하나를 연다 — 파이프라인 수집분의 회차를 서빙 축에 처음 세우는 것이 그 기능이다. 세우기만 하고
 * 기존 행을 고치지 않는 것이 계약이라(D-4) 갱신 메서드는 여전히 없다. 노출 상태 변경은 조회해 온 엔티티의 메서드가 지고 더티 체킹이 실어 나른다.
 */
public interface EpisodeRepository extends Repository<Episode, Long> {

  /**
   * 목록의 모수 — 페이지 창과 무관한 전체 건수의 정의.
   *
   * <p>상수로 빼 둔 것은 <strong>같은 문면이 두 자리에서 쓰이기 때문</strong>이다. 페이지 조회의 건수 질의와, 보여 줄 페이지가 없을 때도 내려야 하는
   * 전체 건수가 같은 모수를 봐야 한다 — 한쪽에만 시즌 필터가 빠지면 「건수는 전 시즌인데 목록은 한 시즌」이 되고 화면의 페이지 번호가 어긋난다.
   */
  String ADMIN_ROW_COUNT =
      """
      select count(e)
        from Episode e
        join Season s on s.id = e.seasonId
       where e.animeId = :animeId
         and (:seasonNumber is null or s.seasonNumber = :seasonNumber)
      """;

  /**
   * 그 회차가 <strong>그 작품에</strong> 있는가.
   *
   * <p>식별자만으로 찾지 않는다. 회차 층 엔드포인트의 경로는 작품과 회차 둘을 모두 담으므로, 회차만 보고 답하면 남의 작품의 회차를 그 작품의 것인 양 읽고 쓰게 된다.
   * 소속이 어긋나는 것과 아예 없는 것은 같은 거절이다.
   */
  boolean existsByIdAndAnimeId(long episodeId, long animeId);

  /**
   * 어드민 회차 목록 한 페이지 — 통산 번호 오름차순.
   *
   * <p>창 자르기와 전체 건수를 <strong>Spring Data가 함께</strong> 낸다. {@code LIMIT}·{@code OFFSET}을 손으로 붙이면 오프셋
   * 계산과 건수 세기가 각자 살게 되고, 둘 중 하나만 어긋나도 「건수는 맞는데 마지막 페이지가 비었다」 같은 형태로만 드러난다.
   *
   * <p>{@code overridden}은 그 회차에 구성 행이 <strong>있는가</strong>다 — 곧 지금 사용자에게 그 회차만의 구성이 나가고 있는가다. 어드민이
   * 화면에서 만들어 두고 아직 반영하지 않은 예외는 서버에 없으므로 이 값에 들어오지 않는다.
   *
   * @param seasonNumber 시즌 필터. {@code null}이면 전 시즌이다
   */
  @Query(
      value =
          """
          select e.id             as episodeId,
                 e.absoluteNumber as absoluteNumber,
                 s.seasonNumber   as seasonNumber,
                 e.episodeNumber  as episodeNumber,
                 t.koText         as title,
                 case when o.id is null then false else true end as overridden,
                 e.publishStatus  as publishStatus
            from Episode e
            join Season s on s.id = e.seasonId
            left join Translation t on t.id = e.titleTranslationId
            left join EpisodeBlockOverride o on o.episodeId = e.id
           where e.animeId = :animeId
             and (:seasonNumber is null or s.seasonNumber = :seasonNumber)
           order by e.absoluteNumber
          """,
      countQuery = ADMIN_ROW_COUNT)
  Page<AdminEpisodeRow> findAdminRows(
      @Param("animeId") long animeId,
      @Param("seasonNumber") Integer seasonNumber,
      Pageable pageable);

  /** 그 작품(또는 그 시즌)의 회차 전체 건수 — 보여 줄 페이지가 없을 때도 화면은 이 값으로 페이지 번호를 그린다. */
  @Query(ADMIN_ROW_COUNT)
  long countAdminRows(@Param("animeId") long animeId, @Param("seasonNumber") Integer seasonNumber);

  /**
   * 「회차 번호 직접 입력」이 가리키는 자리 — 그 번호 앞에 몇 행이 있고, 그 번호가 실재하는가.
   *
   * <p>한 질의로 둘을 함께 세는 것은 두 값이 <strong>같은 모수</strong>에서 나와야 하기 때문이다. 앞선 행 수와 실존 여부를 따로 물으면 시즌 필터가
   * 한쪽에만 걸리는 실수가 조용히 통과한다.
   *
   * <p>통산 번호가 1부터 빈틈없이 이어진다고 가정하지 않는다 — 앞선 행을 세면 번호가 어떻게 배치돼 있든 그 회차가 실제로 몇 번째인지가 나온다.
   */
  @Query(
      """
      select coalesce(sum(case when e.absoluteNumber < :startAbsolute then 1 else 0 end), 0) as precedingCount,
             coalesce(sum(case when e.absoluteNumber = :startAbsolute then 1 else 0 end), 0) as matchCount
        from Episode e
        join Season s on s.id = e.seasonId
       where e.animeId = :animeId
         and (:seasonNumber is null or s.seasonNumber = :seasonNumber)
      """)
  AbsolutePosition findAbsolutePosition(
      @Param("animeId") long animeId,
      @Param("seasonNumber") Integer seasonNumber,
      @Param("startAbsolute") int startAbsolute);

  /**
   * 통산 회차로 짚은 회차 한 행 — 제목 쓰기가 대상을 찾는 유일한 경로다.
   *
   * <p>통산과 (시즌, 시즌 내 회차)를 잇는 변환을 만들지 않는다. {@code absolute_number}가 저장 컬럼인 이유가 곧 계산하면 안 되는 이유다 — 시즌
   * 화수가 바뀌면 같은 튜플의 통산값이 조용히 달라져 게시본에 박힌 번호와 어긋난다.
   *
   * <p>작품을 함께 거는 것은 {@code UNIQUE(anime_id, absolute_number)}의 스코프가 작품이기 때문이다. 작품 없이 통산만으로 찾으면 다른
   * 작품의 같은 번호가 걸린다.
   *
   * @return 그 통산 회차가 아직 서빙 축에 서지 않았으면 비어 있다 — 그 «비어 있음»이 곧 반영 불가 판정이다
   */
  Optional<Episode> findByAnimeIdAndAbsoluteNumber(long animeId, int absoluteNumber);

  /**
   * 그 작품에 회차 행이 <strong>하나라도</strong> 있는가 — 수집분 반영 게이트의 판정값이다.
   *
   * <p>게시 여부를 묻는 새 조회를 만들지 않는다. 메타 게시가 회차 행을 처음 세우므로 <strong>행의 존재 자체가 곧 게시 여부</strong>이고, 그 앞에서는
   * 모든 행이 반영 불가라 실행 수단을 내면 눌러도 전부 실패하는 버튼이 남는다.
   */
  boolean existsByAnimeId(long animeId);

  /**
   * 서빙에 실린 회차 제목 전량 — 수집값과 나란히 놓을 축이다.
   *
   * <p>번역 행을 {@code LEFT JOIN}으로 붙인다. 포인터가 비어 있는 회차도 <strong>행 자체는 나와야</strong> «회차는 있는데 제목이 없다»와
   * «회차가 아예 없다»가 갈린다 — 두 상태의 다음 행동이 각각 «반영»과 «메타 게시 재실행»으로 다르다.
   */
  @Query(
      """
      select e.absoluteNumber as absoluteNumber,
             t.koText         as koText,
             t.enText         as enText
        from Episode e
        left join Translation t on t.id = e.titleTranslationId
       where e.animeId = :animeId
       order by e.absoluteNumber
      """)
  List<ServingTitleRow> findServingTitles(@Param("animeId") long animeId);

  /**
   * 그 작품의 회차 하나 — 노출 토글이 대상을 집는 경로다.
   *
   * <p>식별자만으로 찾지 않는 이유는 {@link #existsByIdAndAnimeId(long, long)}와 같다. 다른 점은 <strong>엔티티를
   * 돌려준다</strong>는 것뿐인데, 노출 상태를 바꾸려면 그 행이 영속 컨텍스트에 앉아 있어야 더티 체킹이 UPDATE를 실어 나른다.
   *
   * @return 그 회차가 없거나 남의 작품 것이면 비어 있다 — 두 경우가 같은 거절이다({@code episode-not-found})
   */
  Optional<Episode> findByIdAndAnimeId(long episodeId, long animeId);

  /**
   * 그 작품에 적재된 회차 수 — 게시 축 응답의 {@code loadedEpisodeCount}다.
   *
   * <p>컬럼으로 저장하지 않고 셋다(SD-13). 저장하면 «회차 행 수»와 «저장된 수»가 갈릴 수 있는데, 그 어긋남을 발견할 수단이 없다.
   */
  long countByAnimeId(long animeId);

  /**
   * 적재된 최대 통산 회차 — 게시 축의 경계 상한이다(FR-3).
   *
   * <p><strong>{@code anime.total_episodes}를 쓰지 않는다.</strong> 그 값은 «작품이 몇 화짜리인가»이고 여기서 묻는 것은 «어디까지
   * 적재했는가»다. 미적재 회차는 {@code episode} 행이 없어 게시본도 공개 상태도 가질 수 없으므로, 목록에 세우면 누를 수 없는 회차가 생긴다.
   *
   * @return 회차 행이 0건이면 {@code null} — 그 «없음»이 그대로 응답의 {@code null}이 된다
   */
  @Query("select max(e.absoluteNumber) from Episode e where e.animeId = :animeId")
  Integer findMaxAbsoluteNumber(@Param("animeId") long animeId);

  /**
   * 이미 적재된 회차의 <strong>좌표 전량</strong> — 통산 번호 대조(D-4)의 왼쪽이다.
   *
   * <p>시즌을 조인하는 것은 시즌 번호가 {@code episode} 행에 없기 때문이다. 대조가 «통산 O의 환산 좌표 = 저장된 (시즌, 시즌 내 번호)»라 세 값이 한
   * 행에서 나와야 한다 — 따로 읽어 짝지으면 그 짝짓기가 또 하나의 산식이 된다.
   */
  @Query(
      """
      select e.absoluteNumber as absoluteNumber,
             s.seasonNumber   as seasonNumber,
             e.episodeNumber  as episodeNumber
        from Episode e
        join Season s on s.id = e.seasonId
       where e.animeId = :animeId
       order by e.absoluteNumber
      """)
  List<StoredCoordinateRow> findStoredCoordinates(@Param("animeId") long animeId);

  /**
   * 같이보기 회차 연결(FDH-230)이 짝지을 우리 회차 전부 — 회차 ID·통산·시즌·화를 한 번에 준다(SPEC-FDH-230-api §6.3).
   *
   * <p>시즌을 조인하는 것은 시즌 번호가 {@code episode} 행에 없기 때문이다. 연결안은 우리 통산 순으로 한 줄씩 나간다.
   */
  @Query(
      """
      select e.id             as episodeId,
             e.absoluteNumber as absoluteNumber,
             s.seasonNumber   as seasonNumber,
             e.episodeNumber  as episodeNumber
        from Episode e
        join Season s on s.id = e.seasonId
       where e.animeId = :animeId
       order by e.absoluteNumber
      """)
  List<CowatchLinkRow> findCowatchLinkRows(@Param("animeId") long animeId);

  /**
   * 회차 하나를 세운다 — 메타 게시 전용 통로다.
   *
   * <p>{@code UNIQUE(anime_id, absolute_number)}가 동시 실행의 방어선이다(D-6 · D-9). 그 제약이 {@code DEFERRABLE
   * INITIALLY IMMEDIATE}라 커밋을 기다리지 않고 INSERT 시점에 걸린다 — 재정렬은 이 스토리 밖이라 지연 검사가 필요 없다.
   */
  Episode save(Episode episode);

  /**
   * 저장된 회차 좌표 한 줄 — 통산 번호와 그것이 가리키는 (시즌, 시즌 내 번호).
   *
   * <p>어긋나면 메타 게시가 작품 통째로 거부한다. 스스로 고치지 않는 이유는 D-4에 있다 — 기존 행을 밀면 게시본 키의 {@code N}과 갈린다.
   */
  interface StoredCoordinateRow {

    /** 저장된 통산 회차 번호. */
    int getAbsoluteNumber();

    /** 그 회차가 속한 시즌 번호. */
    int getSeasonNumber();

    /** 시즌 안에서 세는 회차 번호. */
    int getEpisodeNumber();
  }

  /** 같이보기 연결이 짝지을 우리 회차 한 줄. */
  interface CowatchLinkRow {

    long getEpisodeId();

    int getAbsoluteNumber();

    int getSeasonNumber();

    int getEpisodeNumber();
  }

  /** 어드민 회차 목록 한 줄. 별칭이 곧 이 프로젝션의 계약이다. */
  interface AdminEpisodeRow {

    long getEpisodeId();

    /** 작품 통산 회차 번호 — 목록의 정렬 축이자 「회차 번호 직접 입력」이 가리키는 값이다. */
    int getAbsoluteNumber();

    /** 시즌 번호. 시즌이 없는 작품은 1이다. */
    int getSeasonNumber();

    /** <strong>시즌 안에서</strong> 세는 회차 번호 — 통산 번호가 아니다. 두 값을 바꿔 실으면 화면이 조용히 다른 회차를 가리킨다. */
    int getEpisodeNumber();

    /** 회차 제목(한국어). {@code null}이면 소스가 제목을 주지 않았다 — 어드민 화면이 그 자리를 스스로 메운다. */
    String getTitle();

    /** 그 회차만의 구성이 지금 사용자에게 나가고 있는가. */
    boolean getOverridden();

    /**
     * 이 회차의 노출 상태 — 게시본 존재와 <strong>다른 축</strong>이다.
     *
     * <p>회차 게시(FDH-183)가 더한 칸이다. 같은 값을 게시 패널의 「이 회차 가리기」도 짚으므로(SD-10) 두 자리가 함께 바뀌는데, 그것이 성립하려면 목록이
     * 서버 값을 그대로 실어야 한다 — 화면이 자기 편집 상태로 덧칠하면 두 입구가 갈린다.
     */
    AnimePublishStatus getPublishStatus();
  }

  /** 서빙 회차 제목 한 줄 — 통산 회차와 그 회차에 실려 있는 두 언어 값. */
  interface ServingTitleRow {

    /** 통산 회차 번호 — 수집값과 짝지을 축이다. */
    int getAbsoluteNumber();

    /** 서빙에 실린 한국어 제목. 포인터가 비었거나 그 칸이 비었으면 {@code null}이며 둘을 같게 다룬다. */
    String getKoText();

    /** 서빙에 실린 영어 제목. 규칙은 한국어 축과 같다. */
    String getEnText();
  }

  /** 번호 점프의 재료 — 대상 앞의 행 수와 대상의 실존 여부. */
  interface AbsolutePosition {

    /** 그 통산 번호보다 앞에 있는 회차 수. 페이지 번호는 이 값을 페이지 크기로 나눠 얻는다. */
    long getPrecedingCount();

    /** 그 통산 번호를 가진 회차 수 — 0이면 그 작품(또는 그 시즌)에 없는 번호다. */
    long getMatchCount();
  }
}
