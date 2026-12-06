package com.yris.admin.chatbot.dto.interdomain.query;

/**
 * 턴 목록 요청 — 쿼리 파라미터를 <strong>받은 그대로</strong> 문자열로 나른다. 규칙 판정은 service가 한다(SPEC-FDH-356-admin-api
 * §3).
 *
 * <p>정수·시각으로 받으면 형식 위반을 프레임워크가 먼저 4xx로 끊어 카탈로그 슬러그({@code invalid-query})를 잃는다({@code
 * NicknameReviewPageQuery} 선례). 모든 칸은 없으면 {@code null}이다.
 *
 * @param ownerId 회원 식별번호 또는 방문자 번호 — UUID 전체
 * @param from 시간대가 붙은 ISO-8601. {@code [from, to)}
 * @param cursor 양의 정수 문자열 — 이 턴 id보다 작은 턴부터
 * @param size 1~50, 없으면 50
 */
public record ChatbotTurnPageQuery(
    String animeId,
    String ownerId,
    String result,
    String from,
    String to,
    String cursor,
    String size) {

  @Override
  public String toString() {
    return "ChatbotTurnPageQuery[animeId=%s, ownerId=%s, result=%s, from=%s, to=%s, cursor=%s, size=%s]"
        .formatted(animeId, ownerId == null ? "null" : "(set)", result, from, to, cursor, size);
  }
}
