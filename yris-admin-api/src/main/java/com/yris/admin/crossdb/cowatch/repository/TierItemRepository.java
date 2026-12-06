package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.TierItem;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.tier_item} 접근 — 작품 풀 목록·개수·순서와 쓰기 전 잠금.
 *
 * <p>목록과 개수가 같은 조건을 쓴다. 한쪽만 고치면 «전체 30이라면서 2쪽이 비었다»가 된다. 상태는 부르는 쪽이 고른 집합으로 받는다 — DELETED를 빼는 일이
 * 조회마다 흩어지지 않게 그 집합 하나가 맡는다.
 */
public interface TierItemRepository extends JpaRepository<TierItem, Long> {

  /** 목록·개수 공통 조건. {@code pattern}은 소문자로 바꾸고 와일드카드를 이스케이프한 {@code %…%}다. */
  String LISTED_WHERE =
      " where i.status in :statuses"
          + " and (:pattern is null or lower(i.title) like :pattern escape '\\')";

  /** 작품 풀 순서 한 쪽 — {@code sort_order}가 같으면 먼저 넣은 작품이 앞이다. */
  @Query(
      value = "select i from TierItem i" + LISTED_WHERE + " order by i.sortOrder, i.id",
      countQuery = "select count(i) from TierItem i" + LISTED_WHERE)
  Page<TierItem> findPage(
      @Param("statuses") Collection<TierItem.Status> statuses,
      @Param("pattern") String pattern,
      Pageable pageable);

  /** 상태별 개수 — 목록과 같은 조건이다. 개수가 0인 상태는 행이 없다. */
  @Query(
      "select i.status as status, count(i) as count from TierItem i"
          + LISTED_WHERE
          + " group by i.status")
  List<StatusCount> countByStatus(
      @Param("statuses") Collection<TierItem.Status> statuses, @Param("pattern") String pattern);

  /** 다음 추가 자리의 밑변 — DELETED까지 센다. 행이 없으면 0. */
  @Query("select coalesce(max(i.sortOrder), 0) from TierItem i")
  int findMaxSortOrder();

  /** 고치기·삭제·포스터의 첫걸음 — 행을 잠근다. DELETED 판정은 부르는 쪽이 한다. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select i from TierItem i where i.id = :id")
  Optional<TierItem> findByIdForUpdate(@Param("id") long id);

  /** 순서 바꾸기 — 대상 행 전부를 {@code id} 순으로 잠근다. 잠금 순서가 같아 두 순서 저장이 서로 막히지 않는다. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select i from TierItem i where i.status in :statuses order by i.id")
  List<TierItem> findAllForUpdate(@Param("statuses") Collection<TierItem.Status> statuses);

  /** 상태 하나의 개수. */
  interface StatusCount {

    TierItem.Status getStatus();

    long getCount();
  }
}
