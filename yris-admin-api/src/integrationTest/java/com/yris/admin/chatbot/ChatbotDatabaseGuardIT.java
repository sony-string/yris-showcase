package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 챗봇 DB 풀의 보호 장치 — 질의 시간 제한과 읽기 전용(SPEC-FDH-356-admin-api 케이스 15·16, PRD NFR-2). */
class ChatbotDatabaseGuardIT extends ChatbotIntegrationTest {

  private static final Instant AT = Instant.parse("2026-10-25T12:00:00Z");

  @Autowired
  @Qualifier("chatbotJdbcClient")
  JdbcClient chatbotJdbcClient;

  @Test
  @DisplayName("케이스 15 — 다른 연결이 turn 을 ACCESS EXCLUSIVE 로 잠그면 제한(200ms) 뒤 503 chatbot-unavailable")
  void returns503WhenQueryTimesOut() throws Exception {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, AT, AT);
    turn(conversation, AT, "질문", "answered");

    try (Connection locker = chatbotWritableDataSource.getConnection();
        Statement statement = locker.createStatement()) {
      locker.setAutoCommit(false);
      statement.execute("LOCK TABLE turn IN ACCESS EXCLUSIVE MODE");

      Reply reply = get("/v1/chatbot/turns");

      assertThat(reply.status()).isEqualTo(503);
      assertThat(reply.type()).isEqualTo("chatbot-unavailable");
      assertThat(reply.json().path("detail").asString())
          .startsWith("chatbot database unavailable")
          .doesNotContain("SELECT");
      locker.rollback();
    }
  }

  @Test
  @DisplayName("케이스 16 — chatbotJdbcClient 로 INSERT 하면 읽기 전용 트랜잭션 오류로 실패한다")
  void rejectsWritesThroughChatbotPool() {
    assertThatThrownBy(
            () ->
                chatbotJdbcClient
                    .sql(
                        "INSERT INTO model_price (model, embedding_usd_micro_per_1m, effective_from)"
                            + " VALUES ('x', 1, now())")
                    .update())
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("read-only transaction");
    assertThat(chatbotDb.sql("SELECT count(*) FROM model_price").query(Long.class).single())
        .isZero();
  }
}
