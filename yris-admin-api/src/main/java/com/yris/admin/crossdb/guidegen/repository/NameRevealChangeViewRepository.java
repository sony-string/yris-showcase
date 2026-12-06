package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 공개 회차 변경 기록의 읽기 전용 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>도메인 타입이 등록 설정 뷰인 근거는 {@link NameRevealViewRepository}와 같다. {@link Repository} 마커만 상속한다 —
 * 저장·삭제를 열지 않는다.
 */
public interface NameRevealChangeViewRepository
    extends Repository<OnboardingRegistrationView, Long> {

  /**
   * 한 쪽 — 시각 내림 → 변경 번호 내림. 창 자르기와 전체 수는 Spring Data가 함께 낸다.
   *
   * @param pageable 0부터 세는 쪽 요청. 범위를 넘으면 내용이 빈 쪽이 오고 그것도 정상 응답이다
   */
  @Query(
      value = ContractViewSql.NAME_REVEAL_CHANGE_SELECT,
      countQuery = ContractViewSql.NAME_REVEAL_CHANGE_COUNT,
      nativeQuery = true)
  Page<ChangeRow> findChangePage(@Param("animeId") long animeId, Pageable pageable);

  /** 작품 전체 변경 기록 수 — 오프셋이 넘치는 쪽은 쪽 조회 없이 이 수만 읽는다. */
  @Query(value = ContractViewSql.NAME_REVEAL_CHANGE_COUNT, nativeQuery = true)
  long countChanges(@Param("animeId") long animeId);

  /** 변경 기록 한 줄 — 배열 열은 JSON 원문, 잡 번호는 문자열이다. */
  interface ChangeRow {

    long getChangeId();

    String getNameKey();

    String getGroupKey();

    String getKind();

    /** 줄의 대표 표기. 정책 줄이 지워졌으면 {@code null}이다. */
    String getSurface();

    String getChangeKind();

    Integer getBeforeRevealStart();

    Integer getAfterRevealStart();

    String getBeforeBasis();

    String getAfterBasis();

    String getAddedSurfaces();

    /** 세션 계정 id 또는 {@code pipeline}. */
    String getActorName();

    String getReason();

    String getJobId();

    Instant getCreatedAt();
  }
}
