package com.yris.core.common;

/**
 * 계정 종류 — {@code users.kind}에 {@code name()}(대문자)으로 들어간다(ARCH-FDH-336 §4 · V29).
 *
 * <p>{@code SYSTEM}은 어드민이 만드는 비회원 봇 계정이다. 행은 admin-api가 직접 쓰고 core는 읽기만 한다 — 가입은 이 값을 쓰지 않고 DB 기본값
 * {@code MEMBER}를 받는다. 세션 갱신이 이 값으로 동의 판정을 건너뛰고 AT에 {@code kind} 클레임을 싣는다(LD-7).
 *
 * <p><b>users가 아니라 common에 있는 이유</b>: {@code users} 엔티티와 {@code common.token}의 AT 발급이 같은 타입을 쓴다.
 * users 엔티티 옆에 두면 common이 엔티티 레이어를 참조하게 되어 ArchUnit 룰 1(common은 어느 레이어도 참조하지 않는다)에 걸린다.
 */
public enum UserKind {
  MEMBER,
  SYSTEM
}
