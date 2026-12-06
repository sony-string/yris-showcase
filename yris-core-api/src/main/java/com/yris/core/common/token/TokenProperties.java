package com.yris.core.common.token;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 토큰·티켓 구현값 (SPEC §3 토큰·쿠키 구현값 표).
 *
 * <p>키는 세 벌이다 — AT는 {@code accessSigningSecret}, RT는 {@code refreshSigningSecret}(각각 HS256 대칭 키),
 * 티켓은 {@code ticketSecret}(JWE 전용 키). AT·RT 키가 같으면 RT를 Bearer로 내밀어 AT로 쓸 수 있고, 블랙리스트는 재발급 경로에서만 보므로
 * 로그아웃한 RT도 통과한다(케이스 45) — 그래서 한 값으로 합치지 않는다.
 *
 * @param accessSigningSecret AT 서명 시크릿 — 배포 시 환경 변수 주입, 회전은 1차 수동 교체(전 세션 무효 수용)
 * @param refreshSigningSecret RT 서명 시크릿 — AT 키와 분리, 회전은 AT 키와 같다
 * @param ticketSecret 티켓 암호화 시크릿 — 서명 키와 분리(2b 확정)
 * @param accessTokenTtl AT 수명 10분(auth.md 2026-07-17 확정)
 * @param refreshTokenTtl RT 수명 14일 — 회전 시 슬라이딩 재부여
 * @param ticketTtl 가입·재동의 티켓 공통 수명 10분
 */
@ConfigurationProperties(prefix = "yris.auth.token")
public record TokenProperties(
    String accessSigningSecret,
    String refreshSigningSecret,
    String ticketSecret,
    Duration accessTokenTtl,
    Duration refreshTokenTtl,
    Duration ticketTtl) {}
