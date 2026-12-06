package com.yris.cowatch.common.security;

import com.yris.cowatch.common.profile.DisplayName;

/**
 * 비회원 토큰으로 온 REST 요청의 비회원 — 핸들러 인자로 받으면 회원·시스템 계정 요청에서는 null이다.
 *
 * <p>접속 IP와 User-Agent는 비회원 운영 기록과 비번방 시도 제한(IP 키)에만 쓴다. 회원 요청에는 이 값을 만들지 않는다.
 *
 * @param name 토큰이 실어 온 이름과 식별 코드 — {@code userId}가 비회원 번호다
 * @param clientIp 프록시 헤더를 오른쪽부터 읽은 첫 공인 주소, 없으면 소켓의 원격 주소
 * @param userAgent {@code User-Agent}(256자까지). 없으면 null
 */
public record GuestRequester(DisplayName name, String clientIp, String userAgent) {}
