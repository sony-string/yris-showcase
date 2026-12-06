package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 링크 직접 넣기 — 소속 작품은 어드민 확장이 확인한 값이다.
 *
 * @param netflixVideoId 본문 원문 — 넣을 넷플릭스 회차 ID
 * @param ownerNetflixTitleId 본문 원문 — 그 회차가 속한 넷플릭스 작품. 그 칸의 지금 자동 링크 ID나 사라진 링크 ID면 null이어도 된다
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record SetNetflixLinkCommand(
    long cowatchTitleId,
    long cowatchEpisodeId,
    JsonNode netflixVideoId,
    JsonNode ownerNetflixTitleId,
    String extensionVersion,
    String actorName) {}
