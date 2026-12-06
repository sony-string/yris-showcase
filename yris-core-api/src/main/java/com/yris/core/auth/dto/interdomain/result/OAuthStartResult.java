package com.yris.core.auth.dto.interdomain.result;

import java.net.URI;

/**
 * OAuth 시작 결과.
 *
 * @param authorizationUri provider 인가 화면
 * @param state 쿠키로 심을 난수 — 콜백에서 쿼리 값과 대조한다
 */
public record OAuthStartResult(URI authorizationUri, String state) {}
