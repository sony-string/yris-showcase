package com.yris.core.users.dto.interdomain.query;

/** 프로필 3종 조회 입력 — {@code GET /v1/users/me}(NFR-2). */
public record UserProfileQuery(Long userId) {}
