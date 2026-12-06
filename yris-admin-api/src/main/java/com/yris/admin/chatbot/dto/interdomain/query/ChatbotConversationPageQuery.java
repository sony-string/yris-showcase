package com.yris.admin.chatbot.dto.interdomain.query;

/**
 * 대화 목록 요청 — 쿼리 파라미터를 받은 그대로 나른다({@link ChatbotTurnPageQuery}와 같은 이유). 모든 칸은 없으면 {@code null}이다.
 *
 * @param cursor {@code <last_turn_at의 유닉스 마이크로초>_<대화 UUID>}
 */
public record ChatbotConversationPageQuery(
    String animeId, String ownerId, String from, String to, String cursor, String size) {

  @Override
  public String toString() {
    return "ChatbotConversationPageQuery[animeId=%s, ownerId=%s, from=%s, to=%s, cursor=%s, size=%s]"
        .formatted(animeId, ownerId == null ? "null" : "(set)", from, to, cursor, size);
  }
}
