package com.yris.core.common.security;

import java.util.Optional;
import java.util.UUID;

/**
 * 인증 사용자 조회 공통 경로의 활성 검사 + 식별자 환산 (ARCH §6 D-1 · D-10 · §7 완화책).
 *
 * <p>soft-delete로 전환한 대가로 <b>탈퇴 계정의 잔여 AT</b>가 최대 10분간 유효한 서명을 갖는다. 그 표면을 닫는 곳이 여기다 — 구현은 {@code
 * users} 도메인이 {@code deleted_at IS NULL}로 한다. 토큰의 {@code sub}가 {@code uid}이므로(§6 D-10) 활성 검사와 <b>내부
 * id 환산</b>이 한 조회다 — 환산을 이 경계 밖으로 흘리면 uid·내부 id 두 식별자가 도메인 코드에 섞인다.
 *
 * <p>인터페이스가 common에 있는 이유: 검사를 <b>공통 경로 한 곳</b>(AT 인증 필터)에 두어야 엔드포인트가 늘어도 빠뜨릴 자리가 없는데, common은 도메인
 * 패키지를 참조할 수 없다(ArchUnit). 그래서 common이 계약을 선언하고 {@code users}가 구현을 제공한다.
 */
public interface ActiveUserGuard {

  /** 활성 계정의 내부 식별자. 없는 계정·탈퇴 계정은 빈 Optional이다. */
  Optional<Long> resolveActiveId(UUID uid);
}
