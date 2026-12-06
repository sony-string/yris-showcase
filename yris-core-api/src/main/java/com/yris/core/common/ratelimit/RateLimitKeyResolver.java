package com.yris.core.common.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;

/**
 * 규칙이 세는 단위를 요청에서 뽑는다.
 *
 * <p>키를 못 뽑으면 그 요청은 규칙을 건너뛴다 — 예컨대 사용자 키 규칙에 비로그인 요청이 오면 「모두 한 버킷」으로 접히는 것보다 통과가 낫다(그런 경로는 IP 규칙을
 * 따로 두면 된다).
 */
public interface RateLimitKeyResolver {

  /** 설정의 {@code key} 값과 맞추는 이름. */
  String key();

  Optional<String> resolve(HttpServletRequest request);
}
