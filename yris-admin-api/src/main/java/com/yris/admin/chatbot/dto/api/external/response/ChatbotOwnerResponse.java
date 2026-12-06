package com.yris.admin.chatbot.dto.api.external.response;

/**
 * 사용자 — 식별번호만 낸다(PRD NFR-3). 닉네임·이메일 같은 회원 정보는 싣지 않는다.
 *
 * @param kind {@code member}·{@code visitor}
 * @param id 회원 식별번호 또는 방문자 번호
 */
public record ChatbotOwnerResponse(String kind, String id) {}
