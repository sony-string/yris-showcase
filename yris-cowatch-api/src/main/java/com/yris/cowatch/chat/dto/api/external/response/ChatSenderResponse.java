package com.yris.cowatch.chat.dto.api.external.response;

import java.util.UUID;

/**
 * 작성자.
 *
 * @param userId 작성자 UUID
 * @param nickname 닉네임 — 조회 실패 시 null
 * @param nicknameCode 닉네임 식별 코드 — 조회 실패 시 null
 */
public record ChatSenderResponse(UUID userId, String nickname, String nicknameCode) {}
