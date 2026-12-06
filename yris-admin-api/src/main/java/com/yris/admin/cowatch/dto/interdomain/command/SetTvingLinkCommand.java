package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * TVING 링크 직접 넣기(T6) — 소속 작품·길이·구간·판은 어드민 확장이 확인한 값이다. 칸은 모두 본문 원문이다.
 *
 * @param ownerTvingTitleId 그 칸의 지금 자동 코드나 사라진 코드면 null이어도 된다. 영화는 영화 코드
 * @param version 영화 판(FDH-409 SD-41). TV 작품은 null(키 없음)이어야 한다
 */
public record SetTvingLinkCommand(
    long cowatchTitleId,
    long cowatchEpisodeId,
    JsonNode videoId,
    JsonNode ownerTvingTitleId,
    JsonNode runtimeSec,
    JsonNode openingSec,
    JsonNode recapSec,
    JsonNode version,
    String extensionVersion,
    String actorName) {}
