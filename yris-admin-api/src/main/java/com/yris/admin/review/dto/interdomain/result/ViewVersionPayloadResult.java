package com.yris.admin.review.dto.interdomain.result;

import tools.jackson.databind.JsonNode;

/**
 * 고른 판의 본문.
 *
 * @param payload 게시본 봉투째 — 자바 타입으로 역직렬화하지 않는다. 미지 필드가 사라지면 화면이 그리는 판이 실제와 달라진다
 */
public record ViewVersionPayloadResult(JsonNode payload) {}
