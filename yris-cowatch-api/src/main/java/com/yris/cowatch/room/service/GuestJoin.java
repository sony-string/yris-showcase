package com.yris.cowatch.room.service;

import com.yris.cowatch.common.profile.DisplayName;

/**
 * 비회원 입장의 요청 정보 — 회원 입장에는 만들지 않는다.
 *
 * @param name 토큰이 실어 온 이름 — 그 방 이름을 새로 받지 못하면 대신 쓴다
 * @param clientIp 접속 IP — 입장 코드 시도를 사용자 키에 더해 이 IP 키로도 센다(같은 한도)
 * @param acceptLanguage 입장 요청의 {@code Accept-Language} — 그 방 이름의 언어를 정한다. 없으면 null
 */
public record GuestJoin(DisplayName name, String clientIp, String acceptLanguage) {}
