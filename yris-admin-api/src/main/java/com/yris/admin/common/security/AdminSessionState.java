package com.yris.admin.common.security;

import java.time.Duration;
import java.time.Instant;

/**
 * 서버 세션이 들고 있는 전부.
 *
 * <p>만료 시각을 담지 않는 것이 요점이다 — 담으면 발급 시각과 만료 시각이 갈릴 여지가 생긴다. 만료는 저장하지 않고 {@link #expiresAt(Duration)}로
 * 매번 계산하므로, 응답으로 내려준 값과 인터셉터가 거부하는 시점이 언제나 같다.
 *
 * @param accountId 로그인한 계정 ID. 비어 있을 수 없다 — 검수·게시 계약의 행위자 이름이 이 값이다
 * @param issuedAt 세션 발급 시각. 요청을 처리해도 갱신하지 않는다(슬라이딩 만료가 아니다)
 */
public record AdminSessionState(String accountId, Instant issuedAt) {

  public Instant expiresAt(Duration sessionTtl) {
    return issuedAt.plus(sessionTtl);
  }
}
