package com.yris.core.auth.dto.interdomain.result;

/**
 * 비회원 토큰 발급 결과 — AT는 응답 본문으로, 쿠키 값은 만료를 다시 센 새 값으로 실린다.
 *
 * @param accessToken 비회원 AT
 * @param guestToken 비회원 쿠키 값
 */
public record GuestSessionResult(String accessToken, String guestToken) {}
