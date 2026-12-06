package com.yris.core.banner.dto.interdomain.query;

import com.yris.core.common.Language;

/**
 * 메인 배너 한 칸 조회.
 *
 * @param lang 언어권 — 웹 경계가 {@code Accept-Language}에서 판정한 값
 * @param device {@code pc|mobile} — 웹 경계에서 검증을 마친 값
 */
public record MainBannerQuery(Language lang, String device) {}
