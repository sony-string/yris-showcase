package com.yris.core.users.dto.interdomain.result;

import java.util.UUID;

/**
 * 계정 식별 결과 — 식별자만 넘긴다.
 *
 * <p>식별자가 두 개인 것은 용도가 갈리기 때문이다: {@code userId}(내부)는 서버 안 도메인 협력(동의 판정·프로필 갱신)에, {@code uid}는 서버 밖으로
 * 나가는 토큰·티켓의 {@code sub}에 쓴다(§6 D-10 — 내부 id는 토큰에 싣지 않는다).
 *
 * <p>프로필을 함께 싣지 않는 것은 의도다: 소비자(auth)는 토큰의 {@code sub}를 정하는 데에만 이 값을 쓰고, 표시용 프로필은 별도 조회 엔드포인트가
 * 정본이다(auth.md FE 공통 규칙).
 */
public record AccountResult(Long userId, UUID uid) {}
