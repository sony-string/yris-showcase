package com.yris.cowatch.chat.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 채팅 방 설정 저장 본문 {@code {"joinNotice": false}}. 모르는 필드는 무시한다.
 *
 * @param joinNotice 입장 알림 켬 — JSON {@code true}·{@code false}만. 없음·null은 검증이, 문자열·숫자는 클린챗 설정과 같은
 *     엄격한 불리언 읽기가 {@code invalid-request}로 막는다
 */
public record ChatRoomSettingRequest(
    @NotNull @JsonDeserialize(using = CleanbotSettingRequest.StrictBoolean.class)
        Boolean joinNotice) {}
