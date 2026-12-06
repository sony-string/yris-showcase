package com.yris.admin.character.dto.api.external.response;

import java.util.UUID;

/**
 * 결정 적재 응답.
 *
 * @param commandId 새 명령 번호 — 반영 전 취소가 이 값으로 대상을 지목한다
 */
public record CharacterDecisionResponse(UUID commandId) {}
