package com.yris.core.auth.dto.api.external.response;

/**
 * {@code POST /auth/refresh} · {@code POST /auth/guest} 200 응답.
 *
 * <p>AT는 응답 바디로만 나간다 — 리다이렉트 URL(쿼리·프래그먼트)에 실으면 브라우저 히스토리·Referer로 샌다(auth.md).
 */
public record AccessTokenResponse(String accessToken) {}
