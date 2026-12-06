package com.yris.core.banner.dto.interdomain.query;

import com.yris.core.common.Language;

/**
 * 이벤트 목록 조회.
 *
 * @param lang 언어권 — 웹 경계가 {@code Accept-Language}에서 판정한 값
 */
public record EventListQuery(Language lang) {}
