package com.yris.admin.review.dto.api.external.response;

import tools.jackson.databind.JsonNode;

/**
 * 고른 판의 본문 하나.
 *
 * @param payload 그 판의 게시본 봉투째 — 인물 관계도의 이미지 키만 완성 주소로 바뀌고 나머지는 저장된 그대로다
 */
public record ViewVersionDetailResponse(JsonNode payload) {}
