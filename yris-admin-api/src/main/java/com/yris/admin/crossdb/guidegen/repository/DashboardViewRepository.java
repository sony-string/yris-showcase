package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 대시보드 조회 3종이 계약 뷰를 읽는 자리. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>엔티티 그래프가 아니라 네이티브 쿼리 + 인터페이스 프로젝션이다. 뷰 넷의 {@code LEFT JOIN}, 상태로 거른 집계, 표시명 폴백으로 정렬하는 것까지가
 * SQL의 자연 표현이고, 읽기 전용 표면에 그 밖에 필요한 것이 없다(등록 작품 목록 조회가 같은 형태를 먼저 세웠다).
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속하는 것은 이 표면에 필요한 조회가 아래 넷뿐이기 때문이다 — CRUD를
 * 물려받으면 읽기 전용 뷰에 {@code save}·{@code delete}가 열린다. 도메인 타입이 등록 설정 뷰인 것도 그 표면이 모수이기 때문이고, 조회가 실제로 그
 * 엔티티를 만들어 내지는 않는다.
 */
public interface DashboardViewRepository extends Repository<OnboardingRegistrationView, Long> {

  /** 요약 타일 4수치. 집계 쿼리라 등록이 0건이어도 행 하나가 온다(값이 전부 0인 행이다). */
  @Query(value = ContractViewSql.DASHBOARD_SUMMARY, nativeQuery = true)
  DashboardSummaryRow findSummary();

  /**
   * 목록 한 페이지 — 창 자르기와 전체 건수를 <strong>Spring Data가 함께</strong> 낸다.
   *
   * <p>{@code LIMIT}·{@code OFFSET}을 손으로 붙이지 않는다. 그것을 직접 쓰면 페이지 번호를 오프셋으로 옮기는 셈과 전체 건수를 세는 호출이 각자
   * 살게 되고, 둘 중 하나만 어긋나도 «건수는 17인데 마지막 페이지가 비었다» 같은 형태로만 드러난다.
   *
   * <p>정렬은 여전히 SQL이 고정한다 — 표시명 폴백 식으로 정렬하므로 그 식을 아는 자리가 쿼리 하나여야 한다. 호출부는 정렬을 싣지 않은 페이지 요청만 넘긴다.
   *
   * @param pageable 0부터 세는 페이지 요청. 범위를 넘어서면 내용이 빈 페이지가 오고 그것도 정상 응답이다
   */
  @Query(
      value = ContractViewSql.ANIME_WORKSPACE_SELECT + ContractViewSql.ANIME_WORKSPACE_ORDER,
      countQuery = ContractViewSql.REGISTERED_ANIME_COUNT,
      nativeQuery = true)
  Page<AnimeWorkspaceRow> findWorkspacePage(Pageable pageable);

  /** 페이지 작품의 시즌별 회차 수 — 작품·시즌 오름차순. 회차 축이 없는 작품은 행이 없다. */
  @Query(value = ContractViewSql.ANIME_EPISODE_SEASONS, nativeQuery = true)
  List<EpisodeSeasonRow> findEpisodeSeasons(@Param("animeIds") Collection<Long> animeIds);

  /** 페이지 작품의 마지막 검수 — 사람이 일으킨 전이가 없는 작품은 행이 없다. */
  @Query(value = ContractViewSql.ANIME_LAST_REVIEWS, nativeQuery = true)
  List<LastReviewRow> findLastReviews(@Param("animeIds") Collection<Long> animeIds);

  /**
   * 검색 제안 — 상한까지만 온다.
   *
   * @param titlePattern 제목 네 축에 걸 소문자 {@code LIKE} 패턴. 와일드카드는 이미 이스케이프돼 있다
   * @param identifierText 식별자 축에 걸 검색어. 검색어가 숫자가 아니면 빈 문자열이고, 그때 이 축은 아무것도 매치하지 않는다
   */
  @Query(value = ContractViewSql.ANIME_SEARCH, nativeQuery = true)
  List<AnimeSearchRow> search(
      @Param("titlePattern") String titlePattern, @Param("identifierText") String identifierText);

  /**
   * 요약 한 행.
   *
   * <p>프로젝션은 속성명을 밑줄 이름으로 되돌려 튜플에서 찾으므로 SQL 별칭이 {@code snake_case}여야 매칭이 성립한다.
   */
  interface DashboardSummaryRow {

    /** 등록 작품 수 — 철회분을 포함한 전량이다. */
    long getAnimeCount();

    /** 잡이 큐에 있거나 도는 중인 작품 수. */
    long getRunningAnimeCount();

    /** 최근 실행이 실패로 끝난 작품 수. */
    long getFailedAnimeCount();

    /** 검수 대기 뷰 수 — 전 작품 합이다. */
    long getPendingReviewViewCount();
  }

  /** 목록 한 행 — 별칭이 곧 계약이다. 값의 뜻은 계약 뷰의 컬럼 설명이 정본이고 여기서 재서술하지 않는다. */
  interface AnimeWorkspaceRow {

    long getAnimeId();

    /** 표시명 — 조립식이 폴백까지 처리하므로 비어 있는 경우가 없다. */
    String getDisplayTitle();

    /** 최근 잡 상태. {@code null}이면 실행 이력이 아예 없다. */
    String getLatestJobStatus();

    int getJobCount();

    Integer getRequestedStart();

    Integer getRequestedEnd();

    long getPendingReviewViewCount();

    boolean getWithdrawn();
  }

  /** 작품 한 시즌의 회차 수. 시즌은 회차 축 열이 비어 있으면 {@code null}이다. */
  interface EpisodeSeasonRow {

    long getAnimeId();

    Integer getSeason();

    int getRegisteredCount();

    int getGeneratedCount();

    int getPublishedCount();

    int getHiddenCount();
  }

  /** 작품의 마지막 검수 한 줄. */
  interface LastReviewRow {

    long getAnimeId();

    String getActorName();

    Instant getOccurredAt();
  }

  /** 검색 제안 한 줄. 화면이 그리는 값은 표시명뿐이고 식별자는 이동 대상이다. */
  interface AnimeSearchRow {

    long getAnimeId();

    String getDisplayTitle();
  }
}
