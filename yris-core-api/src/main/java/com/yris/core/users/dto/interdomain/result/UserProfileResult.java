package com.yris.core.users.dto.interdomain.result;

/** 표시 3종 — 헤더 계정 영역이 그리는 전부다. 그 외 필드는 여기에도, 응답에도 없다. */
public record UserProfileResult(String nickname, Long nicknameCode, String email) {}
