package com.yris.cowatch.guest.repository;

import java.time.Instant;
import java.util.UUID;

/**
 * 비회원 접속 기록 한 행.
 *
 * @param guestId 비회원 번호
 * @param kind {@code JOIN}·{@code CONNECT}
 * @param roomId 입장한 방(r_…) — 연결이면 null
 * @param clientIp 접속 IP
 * @param userAgent User-Agent(256자까지)
 * @param at 접속 시각
 */
public record GuestAccessRow(
    UUID guestId, String kind, String roomId, String clientIp, String userAgent, Instant at) {}
