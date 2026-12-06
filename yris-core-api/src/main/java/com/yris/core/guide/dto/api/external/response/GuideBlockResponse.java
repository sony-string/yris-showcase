package com.yris.core.guide.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;

/**
 * 가이드 블록 하나 — {@code view}·{@code fillerOverlay}는 게시본 payload의 <b>무변환 통과</b>다 (D-20 · LD-7).
 *
 * <p>{@code @JsonRawValue}: 서빙은 이 JSON을 타입에 바인딩하지 않는다 — 재조립하면 "조회 경로에 조립 없음"(D-20)이 깨지고, 미지 필드가 조용히
 * 떨어진다. 구조 정본은 {@code yris-guide-generator/contracts/fe-view/}다.
 *
 * @param fillerOverlay 필러 구간에서만 non-null (ai-pipeline §6.14 — N별 물질화가 이미 판정)
 */
public record GuideBlockResponse(
    String type, @JsonRawValue String view, @JsonRawValue String fillerOverlay) {}
