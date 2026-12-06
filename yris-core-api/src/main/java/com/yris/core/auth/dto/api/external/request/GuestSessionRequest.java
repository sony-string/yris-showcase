package com.yris.core.auth.dto.api.external.request;

/**
 * {@code POST /auth/guest} 요청 본문 — 새 비회원을 만들 때만 필요하다.
 *
 * <p>비회원 쿠키가 살아 있으면 본문을 보지 않는다. 쿠키가 없거나 무효일 때 {@code ageConfirmed}가 {@code true}가 아니면 400 {@code
 * age-confirmation-required}다 — 값의 부재와 {@code false}를 가르지 않는다. 둘 다 「확인받지 못했다」다.
 *
 * @param ageConfirmed 사용자가 「만 14세 이상이에요」를 확인했는지
 */
public record GuestSessionRequest(Boolean ageConfirmed) {}
