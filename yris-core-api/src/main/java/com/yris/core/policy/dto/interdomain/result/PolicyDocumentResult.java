package com.yris.core.policy.dto.interdomain.result;

import com.yris.core.common.Language;
import java.time.Instant;

/** 정책 본문 조회 결과 — 최신 발행 버전의 본문·버전·발행일. */
public record PolicyDocumentResult(
    String slug, int version, Instant publishedAt, Language language, String body) {}
