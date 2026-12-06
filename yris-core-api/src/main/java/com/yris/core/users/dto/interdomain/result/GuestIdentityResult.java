package com.yris.core.users.dto.interdomain.result;

import java.util.UUID;

/**
 * 새로 발급한 비회원 신원 — 어디에도 저장되지 않은 값이다.
 *
 * @param uid 비회원 번호 — 회원 {@code users.uid}와 같은 UUID v7 꼴이지만 어느 행도 가리키지 않는다
 * @param nickname 발급 이름
 * @param nicknameCode 0을 채운 6자리 식별 코드 — 저장 숫자가 없으니 표시 문자열로 바로 낸다
 */
public record GuestIdentityResult(UUID uid, String nickname, String nicknameCode) {}
