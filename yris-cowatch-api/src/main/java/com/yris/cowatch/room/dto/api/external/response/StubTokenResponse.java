package com.yris.cowatch.room.dto.api.external.response;

import java.time.Instant;

/**
 * 대체 구현이 발급한 토큰.
 *
 * @param accessToken 액세스 토큰
 * @param expiresAt 만료 시각(ISO-8601 UTC)
 */
public record StubTokenResponse(String accessToken, Instant expiresAt) {}
