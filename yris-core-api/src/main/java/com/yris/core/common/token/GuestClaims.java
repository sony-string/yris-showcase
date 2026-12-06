package com.yris.core.common.token;

import java.util.UUID;

/**
 * 비회원 한 명의 신원 — 비회원 AT와 비회원 쿠키가 같은 값을 싣는다.
 *
 * <p>비회원은 {@code users} 행이 없다. 그래서 같이보기 서버가 이름을 그리는 데 필요한 값(이름·식별 코드)을 토큰이 직접 나른다 — 회원처럼 번호로 프로필을
 * 조회할 곳이 없다.
 *
 * @param uid 비회원 번호({@code sub}) — 회원 {@code users.uid}와 같은 UUID v7 꼴이지만 어느 행도 가리키지 않는다
 * @param nickname 발급 이름
 * @param nicknameCode 0을 채운 6자리 식별 코드
 */
public record GuestClaims(UUID uid, String nickname, String nicknameCode) {}
