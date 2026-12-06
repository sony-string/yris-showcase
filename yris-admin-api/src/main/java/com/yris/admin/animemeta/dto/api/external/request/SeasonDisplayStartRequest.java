package com.yris.admin.animemeta.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 시즌 시작 번호 저장의 바디 {@code {displayStartNumber}} — 0 이상 정수.
 *
 * <p>원문 노드로 받는다. 숫자 타입으로 받으면 Jackson이 {@code 1.5}·{@code "1"}을 정수로 바꿔 받아, 화면이 막은 값이 서버에서 통과한다. 판정은
 * service가 진다 — 프레임워크가 만든 4xx는 {@code detail}이 응답에 나오지 않는다.
 *
 * @param displayStartNumber 요청 원문. 키가 없으면 Java {@code null}이다
 */
public record SeasonDisplayStartRequest(JsonNode displayStartNumber) {}
