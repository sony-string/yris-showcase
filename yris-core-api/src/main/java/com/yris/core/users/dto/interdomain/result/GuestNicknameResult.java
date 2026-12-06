package com.yris.core.users.dto.interdomain.result;

/**
 * 새로 발급한 비회원 이름 — 번호 없이 이름과 식별 코드만이다. 어디에도 저장되지 않은 값이다.
 *
 * @param nickname 발급 이름
 * @param nicknameCode 0을 채운 6자리 식별 코드
 */
public record GuestNicknameResult(String nickname, String nicknameCode) {}
