package com.yris.core.auth.dto.interdomain.result;

/** 세션 갱신 결과 — AT는 응답 바디로, RT는 회전된 새 값으로 쿠키에 실린다(auth.md — AT를 리다이렉트 URL에 싣지 않는다). */
public record RefreshResult(String accessToken, String refreshToken) {}
