package com.yris.cowatch.room.dto.api.external.response;

import java.util.List;

/**
 * 내가 참여 중인 열린 방.
 *
 * @param items 첫 입장이 늦은 방부터. 없으면 빈 배열
 */
public record ParticipationsResponse(List<RoomResponse> items) {}
