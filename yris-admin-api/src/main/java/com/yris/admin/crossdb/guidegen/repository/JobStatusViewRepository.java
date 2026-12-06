package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.JobStatusView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 잡 실행 상태 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 *
 * <p><strong>취소 판정만 네이티브 프로젝션인 이유</strong>: 취소는 «판정 → 계약 함수 호출 → 접수 스탬프 재조회»를 한 트랜잭션 안에서 한다. 판정을
 * 엔티티로 읽으면 그 인스턴스가 영속성 컨텍스트에 남아, 함수가 같은 트랜잭션에서 고친 행을 다시 읽어도 <strong>1차 캐시의 옛 값</strong>이 돌아온다 — 응답에
 * «접수 안 됨»이 실리는 조용한 실패다. 프로젝션 조회는 그 캐시를 지나지 않으므로 판정과 재조회가 같은 메서드 하나로 선다.
 */
public interface JobStatusViewRepository extends Repository<JobStatusView, UUID> {

  /**
   * 한 작품의 잡 전량 — 발주 시각 역순.
   *
   * <p>동시각 동률을 식별자로 끊는다. 순서가 실행마다 흔들리면 20초 주기로 다시 그려지는 목록에서 행이 이유 없이 자리를 바꾼다.
   */
  List<JobStatusView> findByAnimeIdOrderByQueuedAtDescJobIdDesc(long animeId);

  /**
   * 취소 판정·응답 재료 한 줄.
   *
   * @param jobId 대상 잡 식별자
   * @return 행이 없으면 비어 있다 — 그 «비어 있음»이 곧 부재 판정이다
   */
  @Query(value = ContractViewSql.JOB_CANCEL_STATE_SELECT, nativeQuery = true)
  Optional<JobCancelStateRow> findCancelState(@Param("jobId") UUID jobId);

  /**
   * 취소 판정과 접수 스탬프.
   *
   * <p>{@code snake_case} 별칭 규칙은 {@link RegisteredAnimeViewRepository.RegisteredAnimeRow} 참조.
   */
  interface JobCancelStateRow {

    /** 잡의 종단 상태 — 종단이면 취소 통로가 닫힌다. 어휘 소유자는 파이프라인이라 문자열이다. */
    String getStatus();

    /** 접수 시각. {@code null}이면 아직 취소 요청이 없다. */
    Instant getCancelRequestedAt();

    /** 요청자 이름. 접수 시각과 함께 서거나 함께 빈다. */
    String getCancelRequestedBy();
  }
}
