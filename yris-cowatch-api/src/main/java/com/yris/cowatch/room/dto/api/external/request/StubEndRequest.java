package com.yris.cowatch.room.dto.api.external.request;

/**
 * 대체 구현의 방 종료 요청 — 본문은 없어도 된다.
 *
 * @param reason 종료 사유. 없으면 {@code EPISODE_COMPLETED}
 */
public record StubEndRequest(String reason) {}
