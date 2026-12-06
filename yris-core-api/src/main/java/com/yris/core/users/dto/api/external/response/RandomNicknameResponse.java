package com.yris.core.users.dto.api.external.response;

/**
 * {@code GET /v1/visitors/nicknames/random} 200 응답.
 *
 * @param nickname 가입 발급 이름과 같은 모양의 이름 — 꾸미말과 명사를 띄우지 않고 붙인다
 */
public record RandomNicknameResponse(String nickname) {}
