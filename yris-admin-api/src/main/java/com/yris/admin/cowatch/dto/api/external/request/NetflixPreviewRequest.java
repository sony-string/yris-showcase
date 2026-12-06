package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 미리 모으기 본문 {@code {collected, extensionVersion}} — 어드민 확장이 모은 넷플릭스 작품 하나(§3.5).
 *
 * <p>{@code collected}는 원문 노드로 받는다. 숫자 칸의 {@code "81726714"}·{@code 1.5}를 Jackson이 정수로 바꾸지 않게, 검증은
 * service가 진다.
 */
public record NetflixPreviewRequest(JsonNode collected, String extensionVersion) {}
