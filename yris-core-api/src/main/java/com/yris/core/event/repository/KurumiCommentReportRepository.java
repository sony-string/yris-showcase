package com.yris.core.event.repository;

import com.yris.core.event.entity.KurumiCommentReport;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 쿠루미 이벤트 댓글 신고 저장소.
 *
 * <p>넣기가 네이티브인 이유: {@code ON CONFLICT}는 JPQL에 없다. 「있는지 보고 없으면 넣기」로 바꾸면 확인과 삽입 사이가 원자적이지 않아, 같은 사람이
 * 신고를 두 번 누르면 유일 제약 위반 500 이 나거나 신고 수가 두 번 오를 수 있다. 제약을 중재자로 쓰는 한 문장이 그 경합을 DB에 흡수시키고, 돌려준 행 수로 「처음
 * 신고인가」를 안다.
 */
public interface KurumiCommentReportRepository extends Repository<KurumiCommentReport, Long> {

  /**
   * 회원 신고를 넣는다.
   *
   * @return 넣은 행 수 — 같은 회원이 이미 신고했으면 0
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO event_kurumi_comment_report (comment_id, reporter_user_id)
          VALUES (:commentId, :userId)
          ON CONFLICT (comment_id, reporter_user_id) DO NOTHING
          """,
      nativeQuery = true)
  int insertForMember(@Param("commentId") long commentId, @Param("userId") long userId);

  /**
   * 비회원 신고를 넣는다.
   *
   * @return 넣은 행 수 — 같은 방문자 번호가 이미 신고했으면 0
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO event_kurumi_comment_report (comment_id, reporter_visitor_id)
          VALUES (:commentId, :visitorId)
          ON CONFLICT (comment_id, reporter_visitor_id) DO NOTHING
          """,
      nativeQuery = true)
  int insertForVisitor(@Param("commentId") long commentId, @Param("visitorId") UUID visitorId);
}
