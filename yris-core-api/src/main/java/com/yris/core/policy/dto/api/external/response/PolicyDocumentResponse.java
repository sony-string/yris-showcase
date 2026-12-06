package com.yris.core.policy.dto.api.external.response;

import java.time.Instant;

/**
 * {@code GET /v1/policies/{slug}} 200 응답 (SPEC §3).
 *
 * <p>{@code lang}은 enum이 아니라 문자열(ko·en)이다 — 와이어 표현을 내부 enum과 결합하지 않는다(backend/conventions.md enum
 * 표현). 시각은 ISO-8601 UTC(backend/api.md).
 */
public record PolicyDocumentResponse(
    String slug, int version, Instant publishedAt, String lang, String body) {}
