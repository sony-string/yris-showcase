package com.yris.cowatch.room.dto.api.external.request;

/**
 * 대체 구현의 토큰 요청.
 *
 * @param user 고정 사용자 이름 {@code U1}~{@code U4}
 */
public record StubTokenRequest(String user) {}
