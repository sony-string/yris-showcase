package com.yris.cowatch.common.profile;

import java.util.UUID;

/**
 * 표시용 닉네임.
 *
 * @param userId 사용자
 * @param nickname 닉네임(예: 민우)
 * @param nicknameCode {@code #} 없는 숫자 6자리(예: 001233) — {@code #}은 화면이 붙인다
 */
public record DisplayName(UUID userId, String nickname, String nicknameCode) {}
