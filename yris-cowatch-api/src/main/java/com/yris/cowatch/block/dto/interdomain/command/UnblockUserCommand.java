package com.yris.cowatch.block.dto.interdomain.command;

import java.util.UUID;

/**
 * 차단 해제 요청.
 *
 * @param blockerId 해제하는 사람(로그인 사용자)
 * @param targetId 해제할 대상
 */
public record UnblockUserCommand(UUID blockerId, UUID targetId) {}
