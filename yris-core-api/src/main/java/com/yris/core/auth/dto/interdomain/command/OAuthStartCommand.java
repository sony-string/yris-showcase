package com.yris.core.auth.dto.interdomain.command;

import com.yris.core.common.AuthProvider;

/** OAuth 시작 입력 — provider 해석·활성 여부 판정은 컨트롤러가 이미 끝냈다(FR-1). */
public record OAuthStartCommand(AuthProvider provider) {}
