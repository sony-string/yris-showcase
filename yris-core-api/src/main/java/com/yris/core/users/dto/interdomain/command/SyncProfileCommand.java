package com.yris.core.users.dto.interdomain.command;

/**
 * 로그인 동기화 입력 — 이름·사진과 이메일 행을 재로그인(콜백 ⓐ) 시점에 갱신한다(auth.md 팀 결정 2026-07-15).
 *
 * <p>세션 지속 중 provider 측 변경은 따라가지 않는다 — 스테일 표시를 수용하고 별도 재동기화 경로를 두지 않는다.
 *
 * @param emailVerified provider가 준 값 그대로다. 같은 주소에서 내려간 값은 반영되지 않는다({@code UserService.syncProfile})
 */
public record SyncProfileCommand(
    Long userId, String name, String email, boolean emailVerified, String profileImageUrl) {}
