package com.yris.core.policy.dto.interdomain.query;

import com.yris.core.common.Language;

/** 정책 본문 조회 입력 — 버전은 담지 않는다. 서비스가 요청마다 DB에서 정하고, 본문 보관 키는 (슬러그, 버전, 표시 언어)다(ARCH-FDH-289 SD-8). */
public record PolicyDocumentQuery(String slug, Language language) {}
