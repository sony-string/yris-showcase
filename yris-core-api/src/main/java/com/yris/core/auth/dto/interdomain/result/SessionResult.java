package com.yris.core.auth.dto.interdomain.result;

/**
 * 로그인 성립 결과 — 새로 발급된 RT.
 *
 * <p>AT를 함께 주지 않는 것은 계약이다: 가입·재동의 성공은 204 + RT 쿠키이고 FE는 이어서 부팅 refresh로 AT를 받는다(ARCH §9 ①).
 */
public record SessionResult(String refreshToken) {}
