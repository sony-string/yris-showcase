package com.yris.cowatch.common.room;

import java.util.UUID;

/**
 * 방장.
 *
 * @param userId 방장 사용자
 * @param nickname 닉네임. 풀지 못하면 null
 * @param nicknameCode {@code #} 없는 숫자 6자리. 풀지 못하면 null
 */
public record RoomHost(UUID userId, String nickname, String nicknameCode) {}
