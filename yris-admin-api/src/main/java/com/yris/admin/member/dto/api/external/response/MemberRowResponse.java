package com.yris.admin.member.dto.api.external.response;

import java.time.Instant;

/**
 * 회원 목록 한 줄 — 키 넷이 전부다(ARCH-FDH-294 §5, SD-2).
 *
 * @param nicknameCode 0 채움 6자리 문자열
 * @param joinedAt 가입 시각({@code users.created_at})
 */
public record MemberRowResponse(
    String uid, String nickname, String nicknameCode, Instant joinedAt) {}
