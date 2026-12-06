package com.yris.cowatch.block.dto.interdomain.command;

import java.util.UUID;

/**
 * 차단 요청.
 *
 * @param blockerId 차단하는 사람(로그인 사용자)
 * @param targetId 차단할 대상
 * @param roomId 차단한 방 — 비회원을 그 방에서 보이던 이름으로 목록에 풀 때 쓴다. 모르면 null
 */
public record BlockUserCommand(UUID blockerId, UUID targetId, String roomId) {}
