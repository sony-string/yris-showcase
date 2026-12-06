package com.yris.core.users.dto.api.internal.response;

/**
 * {@code POST /v1/internal/guest-nicknames} 200 응답 — 같이보기 서버가 비회원의 방 이름으로 쓴다.
 *
 * @param nickname 발급 이름
 * @param nicknameCode 0을 채운 6자리 식별 코드(예: {@code 004213}) — 표시용 {@code #}는 화면이 붙인다
 */
public record GuestNicknameInternalResponse(String nickname, String nicknameCode) {}
