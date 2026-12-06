package com.yris.cowatch.tierlist.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 티어표 채팅 신고 행 — 메시지 자체는 Redis에만 잠깐 있다. */
@Repository
public class TierChatRepository {

  private final JdbcClient jdbcClient;

  public TierChatRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 신고 한 행.
   *
   * @param authorKey 보낸 사람 {@code visitor:{uuid}}
   * @param authorName 보낸 사람의 표시 이름 — 없으면 null
   * @param body 메시지 원문
   * @param sentAt 보낸 시각
   * @param reporterKey 신고자 {@code member:{uuid}} 또는 {@code visitor:{uuid}}
   */
  public record ReportRow(
      long boardId,
      UUID messageId,
      String authorKey,
      String authorName,
      String body,
      Instant sentAt,
      String reporterKey,
      String reason,
      String reasonText) {}

  public boolean reportExists(UUID messageId, String reporterKey) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (SELECT 1 FROM tier_chat_report
                            WHERE message_id = :message AND reporter_key = :reporter)
            """)
        .param("message", messageId)
        .param("reporter", reporterKey)
        .query(Boolean.class)
        .single();
  }

  /**
   * 신고를 넣는다 — 같은 신고자가 같은 메시지를 이미 신고했으면 아무것도 하지 않는다.
   *
   * @return 넣은 행 수
   */
  public int insertReport(ReportRow row) {
    return jdbcClient
        .sql(
            """
            INSERT INTO tier_chat_report (board_id, message_id, author_key, author_name, body,
                                          sent_at, reporter_key, reason, reason_text)
            VALUES (:board, :message, :authorKey, :authorName, :body,
                    :sentAt, :reporter, :reason, :reasonText)
            ON CONFLICT (message_id, reporter_key) DO NOTHING
            """)
        .param("board", row.boardId())
        .param("message", row.messageId())
        .param("authorKey", row.authorKey())
        .param("authorName", row.authorName())
        .param("body", row.body())
        .param("sentAt", Timestamp.from(row.sentAt()))
        .param("reporter", row.reporterKey())
        .param("reason", row.reason())
        .param("reasonText", row.reasonText())
        .update();
  }
}
