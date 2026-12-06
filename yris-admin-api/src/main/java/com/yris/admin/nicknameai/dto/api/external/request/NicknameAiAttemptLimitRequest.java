package com.yris.admin.nicknameai.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * {@code PUT /v1/nickname-ai/attempt-limit} 본문 — 거절 시도 한도 두 칸. 검사는 service 가 한다.
 *
 * <p>원문 노드로 받는다 — 정수 타입으로 선언하면 {@code "5"}·{@code 5.0} 같은 값을 Jackson 이 정수로 바꿔 받아 «JSON 정수 리터럴만»이
 * 무너진다({@link NicknameAiThresholdsRequest}와 같다). 행위자 칸이 없는 것이 계약이다(세션에서 온다). 모르는 키는 무시한다.
 */
public record NicknameAiAttemptLimitRequest(JsonNode maxRejections, JsonNode windowMinutes) {}
