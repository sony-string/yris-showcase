package com.yris.core.users.dto.interdomain.query;

/**
 * 프로필 일괄 조회 입력 — {@code GET /v1/users/me/profile}.
 *
 * <p>요청 헤더에서 온 값이 없다. 표시 언어를 응답에서 뺐으므로(SD-3) {@code Accept-Language}를 읽을 이유도 함께 사라졌다.
 *
 * @param userId AT로 인증된 사용자
 */
public record ProfileDetailQuery(Long userId) {}
