package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 턴·대화 상세 — 비용·예전 턴·진행 중·없는 대상·대화의 합(SPEC-FDH-356-admin-api 케이스 8~11·14). */
class ChatbotDetailIT extends ChatbotIntegrationTest {

  private static final Instant AT = Instant.parse("2026-10-25T12:00:00Z");

  @Test
  @DisplayName(
      "케이스 8 — 토큰 6120·3840·312·640·48, 단가 2,000,000·500,000·8,000,000·130,000 → costUsdMicro 14102")
  void computesCostLikeChatbot() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, AT, AT);
    long turnId = turn(conversation, AT, "질문", "answered");
    priceTurn(
        turnId,
        6120,
        3840,
        312,
        640,
        48,
        answerPrice("gpt-test", 2_000_000, 500_000L, 8_000_000),
        embeddingPrice("embed-test", 130_000));

    Reply reply = get("/v1/chatbot/turns/" + turnId);

    assertThat(reply.status()).isEqualTo(200);
    JsonNode detail = reply.json();
    assertThat(detail.path("costUsdMicro").asLong()).isEqualTo(14102);
    assertThat(detail.path("totalTokens").asLong()).isEqualTo(7120);
    JsonNode tokens = detail.path("tokens");
    assertThat(tokens.path("prompt").asInt()).isEqualTo(6120);
    assertThat(tokens.path("cached").asInt()).isEqualTo(3840);
    assertThat(tokens.path("completion").asInt()).isEqualTo(312);
    assertThat(tokens.path("reasoning").asInt()).isEqualTo(640);
    assertThat(tokens.path("embedding").asInt()).isEqualTo(48);
    assertThat(detail.path("answer").asString()).isEqualTo("답: 질문");
    assertThat(detail.path("evidence").isArray()).isTrue();
    assertThat(detail.path("evidence").get(0).path("layer").asString()).isEqualTo("block");
    assertThat(detail.path("episodeCutBasis").asString()).isEqualTo("view");
    assertThat(detail.path("firstSentenceMs").asInt()).isEqualTo(1800);
    assertThat(detail.path("durationMs").asInt()).isEqualTo(6400);
    assertThat(detail.path("traceId").asString()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    assertThat(detail.path("model").asString()).isEqualTo("gpt-test");
    assertThat(detail.path("promptVersion").asString()).isEqualTo("guide-chat-v7");
    assertThat(detail.path("animeTitle").asString()).isEqualTo("리제로");

    // 단가 행이 없는 몫은 0이다.
    priceTurn(turnId, 6120, 3840, 312, 640, 48, null, null);
    assertThat(get("/v1/chatbot/turns/" + turnId).json().path("costUsdMicro").asLong()).isZero();
  }

  @Test
  @DisplayName("케이스 9 — trace_id·응답 시간 칸이 NULL 인 예전 턴은 세 칸 null, 나머지 정상")
  void oldTurnHasNullTraceAndTimings() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, AT, AT);
    long turnId = turn(conversation, AT, "예전 질문", "answered");
    chatbotDb
        .sql(
            "UPDATE turn SET trace_id = NULL, first_sentence_ms = NULL, duration_ms = NULL"
                + " WHERE id = :id")
        .param("id", turnId)
        .update();

    JsonNode detail = get("/v1/chatbot/turns/" + turnId).json();

    for (String field : new String[] {"traceId", "firstSentenceMs", "durationMs"}) {
      assertThat(detail.has(field)).as(field).isTrue();
      assertThat(detail.path(field).isNull()).as(field).isTrue();
    }
    assertThat(detail.path("question").asString()).isEqualTo("예전 질문");
    assertThat(detail.path("answer").asString()).isEqualTo("답: 예전 질문");
    assertThat(detail.path("result").asString()).isEqualTo("answered");
  }

  @Test
  @DisplayName("케이스 10 — 진행 중(streaming) 턴은 상세의 result 가 null")
  void streamingTurnDetailHasNullResult() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, AT, AT);
    long turnId = turn(conversation, AT, "진행 중 질문", null);

    JsonNode detail = get("/v1/chatbot/turns/" + turnId).json();

    assertThat(detail.has("result")).isTrue();
    assertThat(detail.path("result").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 11 — 없는 turnId·없는 conversationId → 404 not-found")
  void missingTargetsAre404() {
    for (String path :
        new String[] {
          "/v1/chatbot/turns/999999",
          "/v1/chatbot/turns/abc",
          "/v1/chatbot/conversations/" + UUID.randomUUID(),
          "/v1/chatbot/conversations/not-a-uuid"
        }) {
      Reply reply = get(path);
      assertThat(reply.status()).as(path).isEqualTo(404);
      assertThat(reply.type()).as(path).isEqualTo("not-found");
    }
  }

  @Test
  @DisplayName("케이스 14 — 턴 3개 대화: turns id 오름차순 3개, 토큰 합·비용 합 = 턴 값의 합")
  void conversationDetailSumsTurns() {
    UUID visitor = UUID.randomUUID();
    UUID conversation = visitorConversation(visitor, REZERO, AT, AT.plusSeconds(120));
    long answerPrice = answerPrice("gpt-test", 2_000_000, 500_000L, 8_000_000);
    long embeddingPrice = embeddingPrice("embed-test", 130_000);
    long first = turn(conversation, AT, "첫 질문", "answered");
    long second = turn(conversation, AT.plusSeconds(60), "둘째 질문", "absent");
    long third = turn(conversation, AT.plusSeconds(120), "셋째 질문", "answered");
    priceTurn(first, 6120, 3840, 312, 640, 48, answerPrice, embeddingPrice);
    priceTurn(second, 1000, 0, 100, 0, 20, answerPrice, embeddingPrice);
    priceTurn(third, 500, 200, 50, 10, 0, answerPrice, null);

    Reply reply = get("/v1/chatbot/conversations/" + conversation);

    assertThat(reply.status()).isEqualTo(200);
    JsonNode detail = reply.json();
    assertThat(detail.path("turns")).hasSize(3);
    assertThat(detail.path("turns").get(0).path("turnId").asLong()).isEqualTo(first);
    assertThat(detail.path("turns").get(1).path("turnId").asLong()).isEqualTo(second);
    assertThat(detail.path("turns").get(2).path("turnId").asLong()).isEqualTo(third);
    assertThat(detail.path("turns").get(2).path("answer").asString()).isEqualTo("답: 셋째 질문");

    long tokenSum = 0;
    long costSum = 0;
    for (long turnId : new long[] {first, second, third}) {
      JsonNode turn = get("/v1/chatbot/turns/" + turnId).json();
      tokenSum += turn.path("totalTokens").asLong();
      costSum += turn.path("costUsdMicro").asLong();
    }
    assertThat(detail.path("totalTokens").asLong())
        .isEqualTo(tokenSum)
        .isEqualTo(7120 + 1120 + 560);
    assertThat(detail.path("costUsdMicro").asLong()).isEqualTo(costSum);
    assertThat(costSum).isGreaterThan(14102);
    assertThat(detail.path("turnCount").asLong()).isEqualTo(3);
    assertThat(detail.path("lastQuestion").asString()).isEqualTo("셋째 질문");
    assertThat(detail.path("owner").path("kind").asString()).isEqualTo("visitor");
    assertThat(detail.path("owner").path("id").asString()).isEqualTo(visitor.toString());
    assertThat(detail.path("animeTitle").asString()).isEqualTo("리제로");
  }

  @Test
  @DisplayName("SPEC §8 — yris_core 에서 지워진 작품은 animeTitle 이 작품 번호 문자열이다")
  void deletedAnimeFallsBackToId() {
    UUID conversation = memberConversation(UUID.randomUUID(), 999L, AT, AT);
    long turnId = turn(conversation, AT, "질문", "answered");

    assertThat(get("/v1/chatbot/turns/" + turnId).json().path("animeTitle").asString())
        .isEqualTo("999");
  }
}
