package com.yris.core.users.dto.interdomain.result;

import com.yris.core.common.UserKind;

/**
 * 활성 계정의 내부 id와 계정 종류 — 세션 갱신이 동의 판정을 할지, AT에 {@code kind} 클레임을 실을지 정한다(ARCH-FDH-336 LD-7).
 *
 * @param userId 동의 판정에 넘기는 내부 id
 * @param kind {@code SYSTEM}이면 동의 판정을 건너뛴다
 */
public record ActiveAccountKindResult(Long userId, UserKind kind) {}
