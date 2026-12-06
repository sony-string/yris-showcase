package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * 챗봇 DB에 닿지 못한 채 뜬 앱(SPEC-FDH-356-admin-api 케이스 17) — 풀이 lazy라 기동은 되고, 챗봇 기록 API만 503이다.
 *
 * <p>접속 주소는 {@code …hikari.jdbc-url}로 덮는다. {@code yris.datasource.chatbot.url}은 {@code
 * TestcontainersConfiguration}이 동적 프로퍼티로 넣어 이 파일의 값보다 앞서고, Hikari 바인딩은 그 URL을 쓴 풀 위에 나중에 실린다.
 */
@TestPropertySource(
    properties =
        "yris.datasource.chatbot.hikari.jdbc-url=jdbc:postgresql://localhost:1/yris_chatbot")
class ChatbotDatabaseDownIT extends ChatbotIntegrationTest {

  @Test
  @DisplayName("케이스 17 — 챗봇 DB 없이 앱이 뜨고 다른 API 는 정상, 챗봇 기록 API 넷은 503 chatbot-unavailable")
  void bootsAndFailsOnlyChatbotEndpoints() {
    Reply other = get("/v1/nickname-reviews");
    assertThat(other.status()).isEqualTo(200);

    for (String path :
        new String[] {
          "/v1/chatbot/turns",
          "/v1/chatbot/turns/1",
          "/v1/chatbot/conversations",
          "/v1/chatbot/conversations/7c1e2a90-1b2c-4d3e-8f40-5a6b7c8d9e0f"
        }) {
      Reply reply = get(path);
      assertThat(reply.status()).as(path).isEqualTo(503);
      assertThat(reply.type()).as(path).isEqualTo("chatbot-unavailable");
    }
  }
}
