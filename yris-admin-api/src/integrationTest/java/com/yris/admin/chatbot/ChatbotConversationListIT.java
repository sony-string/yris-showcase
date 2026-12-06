package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 대화 목록 — 기간 겹침과 (마지막 턴 시각, id) 커서(SPEC-FDH-356-admin-api 케이스 12·13). */
class ChatbotConversationListIT extends ChatbotIntegrationTest {

  @Test
  @DisplayName("케이스 12 — 10-25 17:40 시작·17:41 마지막 턴 대화는 17:41~18:00 에서만 보이고 18:00~19:00 에선 안 보인다")
  void filtersByOverlap() {
    Instant started = Instant.parse("2026-10-25T17:40:00+09:00");
    Instant lastTurn = Instant.parse("2026-10-25T17:41:00+09:00");
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, started, lastTurn);
    turn(conversation, started, "첫 질문", "answered");
    turn(conversation, lastTurn, "둘째 질문", "answered");

    Reply overlapping = get(period("2026-10-25T17:41:00+09:00", "2026-10-25T18:00:00+09:00"));
    assertThat(overlapping.ids("conversationId")).containsExactly(conversation.toString());

    Reply after = get(period("2026-10-25T18:00:00+09:00", "2026-10-25T19:00:00+09:00"));
    assertThat(after.status()).isEqualTo(200);
    assertThat(after.json().path("items")).isEmpty();
    assertThat(after.json().path("nextCursor").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "케이스 13 — 대화 60개(마지막 턴 시각이 같은 대화 2개 포함): 50 + 10, 빠짐없이 · 항목마다 turnCount·lastQuestion")
  void pagesThroughConversations() {
    Instant base = Instant.parse("2026-10-25T03:00:00.123456Z");
    Map<String, Integer> expectedTurnCounts = new HashMap<>();
    Map<String, String> expectedLastQuestions = new HashMap<>();
    for (int i = 0; i < 60; i++) {
      // 9번과 10번은 마지막 턴 시각이 같고 첫 묶음의 50번째·둘째 묶음의 첫째 자리에 걸친다 — 커서가 id 로 갈라야 한다.
      Instant lastTurnAt = base.plusSeconds(i == 9 ? 10 * 60 : i * 60L);
      UUID conversation = memberConversation(UUID.randomUUID(), REZERO, base, lastTurnAt);
      int turns = i % 2 + 1;
      String lastQuestion = null;
      for (int t = 0; t < turns; t++) {
        lastQuestion = "대화 %d 질문 %d".formatted(i, t);
        turn(conversation, base.plusSeconds(i * 60L + t), lastQuestion, "answered");
      }
      expectedTurnCounts.put(conversation.toString(), turns);
      expectedLastQuestions.put(conversation.toString(), lastQuestion);
    }

    Reply first = get("/v1/chatbot/conversations");
    assertThat(first.status()).isEqualTo(200);
    assertThat(first.json().path("items")).hasSize(50);
    String cursor = first.json().path("nextCursor").asString();
    assertThat(cursor).matches("^[0-9]+_[0-9a-f-]{36}$");

    Reply second = get("/v1/chatbot/conversations?cursor=" + cursor);
    assertThat(second.json().path("items")).hasSize(10);
    assertThat(second.json().path("nextCursor").isNull()).isTrue();

    List<JsonNode> all = new ArrayList<>();
    first.json().path("items").forEach(all::add);
    second.json().path("items").forEach(all::add);
    assertThat(
            new HashSet<>(
                all.stream().map(item -> item.path("conversationId").asString()).toList()))
        .hasSize(60)
        .isEqualTo(expectedTurnCounts.keySet());
    for (int i = 1; i < all.size(); i++) {
      assertThat(Instant.parse(all.get(i - 1).path("lastTurnAt").asString()))
          .isAfterOrEqualTo(Instant.parse(all.get(i).path("lastTurnAt").asString()));
    }
    for (JsonNode item : all) {
      String id = item.path("conversationId").asString();
      assertThat(item.path("turnCount").asInt()).as(id).isEqualTo(expectedTurnCounts.get(id));
      assertThat(item.path("lastQuestion").asString())
          .as(id)
          .isEqualTo(expectedLastQuestions.get(id));
      assertThat(item.path("animeTitle").asString()).isEqualTo("리제로");
      assertThat(item.path("owner").path("kind").asString()).isEqualTo("member");
    }
  }

  @Test
  @DisplayName("작품·사용자 필터 — 그 작품·그 사용자의 대화만")
  void filtersByAnimeAndOwner() {
    Instant at = Instant.parse("2026-10-25T03:00:00Z");
    UUID visitor = UUID.randomUUID();
    UUID mine = visitorConversation(visitor, REZERO, at, at);
    UUID otherAnime = visitorConversation(visitor, OTHER_ANIME, at, at.plusSeconds(1));
    memberConversation(UUID.randomUUID(), REZERO, at, at.plusSeconds(2));

    assertThat(get("/v1/chatbot/conversations?ownerId=" + visitor).ids("conversationId"))
        .containsExactly(otherAnime.toString(), mine.toString());
    assertThat(
            get("/v1/chatbot/conversations?ownerId=" + visitor + "&animeId=" + REZERO)
                .ids("conversationId"))
        .containsExactly(mine.toString());
  }

  private static String period(String from, String to) {
    return "/v1/chatbot/conversations?from=" + encode(from) + "&to=" + encode(to);
  }
}
