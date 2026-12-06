package com.yris.cowatch.chat.repository;

import com.yris.cowatch.chat.entity.ChatReport;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatReportRepository extends JpaRepository<ChatReport, Long> {

  boolean existsByMessageIdAndReporterUserId(String messageId, UUID reporterUserId);

  /** 신고 제한용 — 이 신고자가 {@code after} 뒤에 접수시킨 행 수. 저장된 행만 세므로 중복 무시·한도 초과·거부는 세지 않는다. */
  long countByReporterUserIdAndCreatedAtAfter(UUID reporterUserId, Instant after);

  /**
   * 신고를 저장한다. 같은 (메시지, 신고자) 행이 이미 있으면 아무것도 쓰지 않는다 — 동시에 들어온 같은 신고를 DB가 하나로 거른다.
   *
   * <p>쓰기 쿼리라 트랜잭션 안에서 불러야 한다.
   *
   * @return 들어간 행 수 — 0이면 중복
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO chat_report
                 (room_id, message_id, reported_user_id, reporter_user_id, reason, reason_text)
          VALUES (:roomId, :messageId, :reportedUserId, :reporterUserId, :reason, :reasonText)
          ON CONFLICT ON CONSTRAINT uq_chat_report_message_reporter DO NOTHING
          """,
      nativeQuery = true)
  int insertIgnoringDuplicate(
      @Param("roomId") String roomId,
      @Param("messageId") String messageId,
      @Param("reportedUserId") UUID reportedUserId,
      @Param("reporterUserId") UUID reporterUserId,
      @Param("reason") String reason,
      @Param("reasonText") String reasonText);
}
