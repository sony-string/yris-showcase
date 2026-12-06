package com.yris.core.users.repository;

import com.yris.core.common.UserKind;

/**
 * 활성 계정의 내부 id와 계정 종류 — 세션 갱신의 활성 검사가 동의 판정을 할지 정하는 데 쓴다(ARCH-FDH-336 LD-7).
 *
 * <p>엔티티를 통째로 싣지 않는다 — 갱신마다 부르는 조회라 두 칸만 읽는다.
 */
public record ActiveUserKindRow(Long id, UserKind kind) {}
