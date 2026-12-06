package com.yris.cowatch.chat.repository;

import com.yris.cowatch.common.id.AnonymizedIds;
import java.util.Collection;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 사용자 번호가 실린 채팅 기록 — 신고와 클린챗 설정.
 *
 * <p>신고 행은 제재 근거라 신고의 보관 기간대로 남기고, 그 사용자의 번호만 줄마다 다른 익명 번호({@link AnonymizedIds})로 바꾼다 — 신고한 사람 칸과
 * 신고당한 사람 칸 모두. 줄마다 다른 값이라 같은 메시지를 신고한 두 사람이 (메시지, 신고한 사람) 유일 제약에서 겹치지 않는다. 클린챗 설정은 그 사람의 것이라 지운다.
 */
@Repository
public class ChatUserRecordRepository {

  private final JdbcClient jdbcClient;

  public ChatUserRecordRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  public int anonymizeReporters(Collection<UUID> userIds) {
    return jdbcClient
        .sql(
            "UPDATE chat_report SET reporter_user_id = "
                + AnonymizedIds.SQL_NEW
                + " WHERE reporter_user_id IN (:userIds)")
        .param("userIds", userIds)
        .update();
  }

  public int anonymizeReported(Collection<UUID> userIds) {
    return jdbcClient
        .sql(
            "UPDATE chat_report SET reported_user_id = "
                + AnonymizedIds.SQL_NEW
                + " WHERE reported_user_id IN (:userIds)")
        .param("userIds", userIds)
        .update();
  }

  public int deleteSettings(Collection<UUID> userIds) {
    return jdbcClient
        .sql("DELETE FROM chat_user_setting WHERE user_id IN (:userIds)")
        .param("userIds", userIds)
        .update();
  }
}
