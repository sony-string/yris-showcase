package com.yris.admin.nicknameai.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * {@code PUT /v1/nickname-ai/thresholds} 본문 — 세 질문의 차단 기준값. 검사는 service 가 한다.
 *
 * <p>원문 노드로 받는다 — 숫자 타입으로 선언하면 {@code "0.7"} 같은 문자열을 Jackson 이 숫자로 바꿔 받아 «숫자만»이 무너진다. 행위자 칸이 없는 것이
 * 계약이다(세션에서 온다). 모르는 키는 무시한다.
 */
public record NicknameAiThresholdsRequest(
    JsonNode inappropriate, JsonNode political, JsonNode impersonation) {}
