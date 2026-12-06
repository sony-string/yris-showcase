package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.ViewTransitionView;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 계약 뷰 {@code v_view_transition}의 읽기 전용 조회.
 *
 * <p>{@link Repository} 마커만 상속한다 — 저장·삭제를 열지 않는다. 뷰는 읽기 전용이고 어드민에 쓰기 권한도 없다.
 */
public interface ViewTransitionViewRepository extends Repository<ViewTransitionView, Long> {

  /**
   * 필터 3축을 걸어 전이 번호 내림차순으로 한 페이지를 읽는다.
   *
   * <p>파라미터는 «값이 없으면 조건이 꺼진다»로 접혀 온다 — 행위자 종류·원인은 빈 문자열, 이름 패턴은 {@code %}, 기간은 열린 경계값. {@code
   * NULL}을 바인딩하지 않는 이유는 {@link AdminActivityViewRepository#findCommandPage}와 같다.
   */
  @Query(
      value =
          ContractViewSql.VIEW_TRANSITION_SELECT
              + ContractViewSql.VIEW_TRANSITION_FILTER
              + ContractViewSql.VIEW_TRANSITION_ORDER,
      countQuery = ContractViewSql.VIEW_TRANSITION_COUNT + ContractViewSql.VIEW_TRANSITION_FILTER,
      nativeQuery = true)
  Page<TransitionRow> findTransitionPage(
      @Param("animeId") long animeId,
      @Param("actorKind") String actorKind,
      @Param("cause") String cause,
      @Param("actorPattern") String actorPattern,
      @Param("occurredFrom") Instant occurredFrom,
      @Param("occurredBefore") Instant occurredBefore,
      Pageable pageable);

  /** 작품 전체 전이 건수 — 필터 무관. */
  @Query(value = ContractViewSql.VIEW_TRANSITION_SUMMARY, nativeQuery = true)
  long countTransitions(@Param("animeId") long animeId);

  /** 전이 한 줄 — 뷰 컬럼 12종 그대로. 게터 이름은 네이티브 결과의 snake_case 열과 짝이다. */
  interface TransitionRow {
    Long getTransitionId();

    long getAnimeId();

    int getBoundaryN();

    String getLang();

    String getBlockType();

    int getVersion();

    String getFromStatus();

    String getToStatus();

    String getActor();

    String getCause();

    String getReason();

    Instant getOccurredAt();
  }
}
