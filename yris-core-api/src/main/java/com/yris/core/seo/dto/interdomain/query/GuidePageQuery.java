package com.yris.core.seo.dto.interdomain.query;

import com.yris.core.common.Language;

/**
 * 가이드 페이지 첫 HTML 요청.
 *
 * @param language 그릴 언어 — 주소에 {@code lang}이 없으면 한국어다
 * @param languageInAddress 주소에 {@code lang}이 있었나. 대표 주소와 화면 안 링크가 그 {@code lang}을 잇는다
 */
public record GuidePageQuery(
    long animeId, int season, int episode, Language language, boolean languageInAddress) {}
