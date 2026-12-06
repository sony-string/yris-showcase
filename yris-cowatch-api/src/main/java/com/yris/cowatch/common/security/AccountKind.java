package com.yris.cowatch.common.security;

/**
 * 액세스 토큰의 계정 종류 — core가 싣는 {@code kind} 클레임을 가른 값이다.
 *
 * <p>회원 토큰에는 {@code kind} 칸이 없다. 시스템 계정은 {@code "SYSTEM"}, 비회원은 {@code "GUEST"}다.
 */
public enum AccountKind {

  /** 가입한 회원 — {@code kind} 칸이 없거나 모르는 값이다. */
  MEMBER,

  /** 어드민이 만든 봇 시스템 계정. */
  SYSTEM,

  /** 비회원 — core에 계정 행이 없고, 이름과 식별 코드를 토큰이 직접 나른다. */
  GUEST
}
