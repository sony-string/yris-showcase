package com.yris.admin.crossdb.chatbot.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.chatbot.ChatbotIntegrationTest;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.ConversationFilter;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.Statement;
import com.yris.admin.crossdb.chatbot.repository.ChatbotHistoryRepository.TurnFilter;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * 목록 질의 다섯 모양이 ARCH-FDH-356 §4의 인덱스를 타고 정렬 노드가 없다(SPEC-FDH-356-admin-api 케이스 18, PRD NFR-1).
 *
 * <p>{@code enable_seqscan}·{@code enable_sort}를 끄고 repository가 실제로 만드는 SQL을 {@code EXPLAIN}한다. 끈
 * 뒤에도 정렬이 남거나 다른 인덱스를 고르면, 그 모양은 운영 데이터가 늘었을 때 기간 전체를 훑거나 정렬한다는 뜻이다.
 */
class ChatbotIndexShapeIT extends ChatbotIntegrationTest {

  private static final int LIMIT = 51;

  /** 정렬 노드 줄 — {@code Merge Append}의 {@code Sort Key:} 줄은 노드가 아니다. */
  private static final Pattern SORT_NODE =
      Pattern.compile("^(->\\s+)?(Incremental )?Sort\\s+\\(cost");

  @Test
  @DisplayName("케이스 18 — 필터 없음·작품·회원·결과 턴 목록과 필터 없는 대화 목록이 각자의 인덱스를 타고 Sort 노드가 없다")
  void listQueriesUseArchIndexes() throws Exception {
    UUID member = UUID.randomUUID();
    Instant at = Instant.parse("2026-10-25T03:00:00Z");
    UUID memberConversation = memberConversation(member, REZERO, at, at);
    UUID visitorConversation = visitorConversation(UUID.randomUUID(), OTHER_ANIME, at, at);
    for (int i = 0; i < 20; i++) {
      turn(memberConversation, at.plusSeconds(i), "회원 질문 " + i, "answered");
      turn(visitorConversation, at.plusSeconds(i), "방문자 질문 " + i, "absent");
    }
    chatbotDb.sql("ANALYZE").update();

    assertPlan(
        ChatbotHistoryRepository.turnListStatement(
            new TurnFilter(null, null, null, null, null, null, LIMIT)),
        "turn_pkey");
    assertPlan(
        ChatbotHistoryRepository.turnListStatement(
            new TurnFilter(REZERO, null, null, null, null, null, LIMIT)),
        "turn_anime_id_idx");
    assertPlan(
        ChatbotHistoryRepository.turnListStatement(
            new TurnFilter(null, member, null, null, null, null, LIMIT)),
        "turn_user_id_idx",
        "turn_visitor_id_idx");
    assertPlan(
        ChatbotHistoryRepository.turnListStatement(
            new TurnFilter(null, null, "absent", null, null, null, LIMIT)),
        "turn_result_id_idx");
    assertPlan(
        ChatbotHistoryRepository.conversationListStatement(
            new ConversationFilter(null, null, null, null, null, null, LIMIT)),
        "conversation_recent_idx");
  }

  private void assertPlan(Statement statement, String... indexes) throws Exception {
    try (Connection connection = chatbotWritableDataSource.getConnection()) {
      JdbcClient client = JdbcClient.create(new SingleConnectionDataSource(connection, true));
      client.sql("SET enable_seqscan = off").update();
      client.sql("SET enable_sort = off").update();
      List<String> plan =
          client
              .sql("EXPLAIN " + statement.sql())
              .params(statement.params())
              .query(String.class)
              .list();
      String text = String.join("\n", plan);
      assertThat(text).as(statement.sql()).contains(indexes);
      assertThat(plan)
          .as(text)
          .noneMatch(line -> SORT_NODE.matcher(line.strip()).find())
          .noneMatch(line -> line.contains("Seq Scan"));
    }
  }
}
