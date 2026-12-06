package com.yris.core.event.repository;

import com.yris.core.event.entity.EventComment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 이벤트 댓글 저장소 — 읽기는 늘 이벤트 키 하나 안에서 한다.
 *
 * <p>목록이 첫 쪽과 다음 쪽으로 메서드가 갈린 것은 {@code :cursor is null} 한 문장으로 합치면 PostgreSQL 이 비어 있는 매개변수의 형을 정하지
 * 못하는 일이 있기 때문이다.
 */
public interface EventCommentRepository extends JpaRepository<EventComment, Long> {

  /** 이 이벤트에서 가리지 않은 댓글의 첫 쪽 — 번호 내림차순(최신순). */
  @Query(
      "select c from EventComment c where c.eventKey = :eventKey and c.hidden = false"
          + " order by c.id desc")
  List<EventComment> findVisible(@Param("eventKey") String eventKey, Limit limit);

  /** 이 이벤트에서 가리지 않은 댓글 중 커서보다 번호가 작은 쪽 — 번호 내림차순(최신순). */
  @Query(
      "select c from EventComment c where c.eventKey = :eventKey and c.hidden = false"
          + " and c.id < :cursor order by c.id desc")
  List<EventComment> findVisibleBefore(
      @Param("eventKey") String eventKey, @Param("cursor") long cursor, Limit limit);

  /** 이 이벤트의 댓글 한 건 — 번호가 있어도 다른 이벤트의 댓글이면 빈 값이다. */
  Optional<EventComment> findByIdAndEventKey(long id, String eventKey);

  /**
   * 신고 수를 하나 올리고, 올린 수가 기준에 닿으면 가림을 켠다 — 한 문장이라 동시에 온 서로 다른 신고자의 수가 빠지지 않는다(행 잠금이 둘을 줄 세운다).
   *
   * <p>PostgreSQL 의 {@code SET} 오른쪽 칸 값은 고치기 전 값이라 {@code report_count + 1} 이 올린 뒤 수다. 한 번 켠 가림은 끄지
   * 않는다.
   */
  @Modifying
  @Query(
      value =
          """
          UPDATE event_comment
             SET report_count = report_count + 1,
                 hidden = hidden OR report_count + 1 >= :threshold
           WHERE id = :id
          """,
      nativeQuery = true)
  void incrementReportCount(@Param("id") long id, @Param("threshold") int threshold);

  /** 가림 여부를 DB 에서 다시 읽는다 — 원자적 UPDATE 는 영속성 컨텍스트의 엔티티를 고치지 않는다. */
  @Query("select c.hidden from EventComment c where c.id = :id")
  boolean findHiddenById(@Param("id") long id);
}
