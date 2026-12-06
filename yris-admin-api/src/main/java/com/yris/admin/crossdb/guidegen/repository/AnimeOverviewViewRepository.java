package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 개요 탭 히어로가 읽는 자리 — 뷰 넷을 <strong>한 쿼리</strong>로 합친다. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>모수가 등록 표면인 것이 이 조회의 핵심이다. 표시명이 나오는 작품 메타에는 <strong>아직 아무것도 수집되지 않은 작품의 행이 없고</strong>, 잡 진행에는
 * 한 번도 돌리지 않은 작품의 행이 없다 — 둘 중 하나를 모수로 삼으면 방금 등록한 작품의 히어로가 통째로 사라진다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다(이 표면에 필요한 조회는 아래 하나뿐이다) — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface AnimeOverviewViewRepository extends Repository<OnboardingRegistrationView, Long> {

  /**
   * 히어로 한 줄.
   *
   * @param animeId 대상 작품
   * @return 등록 이력이 없으면 비어 있다 — 그 «비어 있음»이 곧 부재 판정이다
   */
  @Query(value = ContractViewSql.ANIME_PROGRESS_SELECT, nativeQuery = true)
  Optional<AnimeProgressRow> findProgress(@Param("animeId") long animeId);

  /**
   * 히어로 한 줄 — 별칭이 곧 계약이다.
   *
   * <p>{@code snake_case} 별칭 규칙은 {@link RegisteredAnimeViewRepository.RegisteredAnimeRow} 참조.
   */
  interface AnimeProgressRow {

    /** 표시명 — 조립식이 폴백까지 처리하므로 비어 있는 경우가 없다. */
    String getDisplayTitle();

    /** 실행 이력 건수. 이력이 없으면 0으로 접힌다 — 셈이라 «없음»이 곧 0이다. */
    int getJobCount();

    /** 진행 회차 총합. {@code null}이면 성공까지 간 실효 이력이 없다는 뜻이고, 화면이 값을 지어내면 안 된다. */
    Integer getProgressedThrough();

    /** 최근 잡의 종류. {@code null}이면 실행 이력이 아예 없다. */
    String getLatestJobType();

    /** 최근 잡의 상태. 종류와 함께 서거나 함께 빈다. */
    String getLatestStatus();

    /** 최근 잡의 트레이스 식별자. 잡은 있는데 트레이스가 없을 수 있어 종류와 짝이 아니다. */
    String getLatestTraceId();
  }
}
