package com.yris.core.guide.dto.interdomain.result;

/**
 * 블록 하나 — {@code view}·{@code fillerOverlay}는 직렬화된 JSON 문자열 그대로다(무변환 통과 — D-20).
 *
 * @param fillerOverlay 필러 구간 밖이면 null
 */
public record GuideBlockResult(String type, String view, String fillerOverlay) {}
