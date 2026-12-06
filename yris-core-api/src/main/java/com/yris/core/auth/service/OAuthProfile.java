package com.yris.core.auth.service;

/**
 * provider에서 받아 오는 전부 — 식별자 + 프로필 3종 + 이메일 인증 여부 (auth.md C-4 최소 수집).
 *
 * <p>provider의 access token은 여기 없다: 가입·로그인 시점에만 쓰고 저장하지 않는다(auth.md). 이 record가 어댑터 밖으로 나가는 유일한
 * 값이라, 저장하지 않는다는 규칙이 타입으로 굳는다.
 *
 * @param emailVerified provider의 소유 확인 신호. 응답에 없으면 어댑터가 {@code false}로 채운다
 */
public record OAuthProfile(
    String providerUserId,
    String name,
    String email,
    boolean emailVerified,
    String profileImageUrl) {}
