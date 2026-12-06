package com.yris.core.users.dto.interdomain.query;

import com.yris.core.common.AuthProvider;

/**
 * 소셜 자격 증명으로 활성 계정을 찾는다 — OAuth 콜백 3분기의 첫 갈림(ARCH §9 ①).
 *
 * <p>탈퇴 계정은 결과에 없다 — 그래서 "탈퇴 후 재로그인"이 자동으로 신규 가입 분기(ⓑ)로 간다(FR-13).
 */
public record CredentialAccountQuery(AuthProvider provider, String providerUserId) {}
