package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 넷플릭스 다시 수집 — 어드민 확장이 붙은 작품마다 모은 결과와 직접 링크 확인 답을 올린다.
 *
 * @param collected 본문 원문 {@code CollectedTitle} 배열 — 형식은 service가 본다
 * @param manualChecks 본문 원문 직접 링크 확인 답 배열
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record RefreshNetflixCommand(
    long cowatchTitleId,
    JsonNode collected,
    JsonNode manualChecks,
    String extensionVersion,
    String actorName) {}
