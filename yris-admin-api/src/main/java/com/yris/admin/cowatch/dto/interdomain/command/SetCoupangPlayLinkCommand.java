package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 링크 직접 넣기 — 소속 작품·길이는 어드민 확장이 확인한 값이다. 칸은 모두 본문 원문이다(cowatch-extension#66).
 *
 * @param ownerCoupangPlayTitleId 그 칸의 지금 자동 코드나 사라진 코드면 null이어도 된다
 */
public record SetCoupangPlayLinkCommand(
    long cowatchTitleId,
    long cowatchEpisodeId,
    JsonNode videoId,
    JsonNode ownerCoupangPlayTitleId,
    JsonNode runtimeSec,
    String extensionVersion,
    String actorName) {}
