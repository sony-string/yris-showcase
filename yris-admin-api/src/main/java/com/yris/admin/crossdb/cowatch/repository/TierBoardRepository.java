package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.TierBoard;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.tier_board} 접근 — 어드민 티어표 목록과 제목 바꾸기·삭제.
 *
 * <p>제목과 삭제는 엔티티를 고쳐 저장하지 않고 칸 하나만 고치는 한 문장으로 한다 — 까닭은 {@link TierBoard}에 있다.
 */
public interface TierBoardRepository extends JpaRepository<TierBoard, Long> {

  /** 목록·건수 공통 조건 — 지운 티어표는 빼고, 검색은 제목 패턴이거나 공개 식별자 정확 일치다. {@code pattern}이 null이면 거르지 않는다. */
  String PAGE_WHERE =
      " where b.deletedAt is null and (:pattern is null"
          + " or lower(b.title) like :pattern escape '\\'"
          + " or b.boardUid = :search)";

  /** 최신순 한 쪽. */
  @Query(
      value = "select b from TierBoard b" + PAGE_WHERE + " order by b.id desc",
      countQuery = "select count(b) from TierBoard b" + PAGE_WHERE)
  Page<TierBoard> findPage(
      @Param("pattern") String pattern, @Param("search") String search, Pageable pageable);

  /** 제목 바꾸기·삭제의 첫걸음 — 지운 티어표는 빼고 행을 잠근다. 두 어드민이나 주인과 동시에 바꿔도 감사 기록의 바꾸기 전 제목이 실제 값이다. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select b from TierBoard b where b.boardUid = :boardUid and b.deletedAt is null")
  Optional<TierBoard> findByBoardUidForUpdate(@Param("boardUid") String boardUid);

  @Modifying
  @Query("update TierBoard b set b.title = :title where b.id = :id")
  int rename(@Param("id") long id, @Param("title") String title);

  @Modifying
  @Query("update TierBoard b set b.deletedAt = :now where b.id = :id")
  int markDeleted(@Param("id") long id, @Param("now") Instant now);

  /** 간편 변경 제목의 다음 번호 — 트랜잭션이 되돌려져도 돌려받지 않는다(중간 번호가 빠질 수 있다). */
  @Query(value = "select nextval('tier_board_title_seq')", nativeQuery = true)
  long nextDefaultTitleNumber();
}
