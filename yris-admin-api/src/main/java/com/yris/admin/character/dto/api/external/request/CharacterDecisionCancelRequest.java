package com.yris.admin.character.dto.api.external.request;

/**
 * 반영 대기 결정 취소 본문.
 *
 * <p>검증 애노테이션을 붙이지 않는 근거는 {@link CharacterDecisionRequest}와 같다. 취소자 이름은 받지 않는다 — 세션에서 꺼낸다.
 *
 * @param reason 취소 사유 — 필수다
 */
public record CharacterDecisionCancelRequest(String reason) {}
