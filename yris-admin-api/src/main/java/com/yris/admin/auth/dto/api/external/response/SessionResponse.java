package com.yris.admin.auth.dto.api.external.response;

import java.time.Instant;

/**
 * 현재 세션 — 로그인 응답과 세션 조회 응답이 같은 스키마다.
 *
 * <p>남은 시간을 담지 않고 만료 시각을 담는다. 남은 시간은 응답이 도착하는 순간 이미 낡지만 만료 시각은 낡지 않으므로, 화면은 이 값 하나로 매 초 다시 계산할 수
 * 있다.
 *
 * @param accountId 세션이 나르는 계정 ID
 * @param expiresAt 만료 시각(UTC). 서버가 판정에 쓰는 값 그대로라, 화면에 남은 시간이 있는데 요청이 거부되는 어긋남이 생기지 않는다
 */
public record SessionResponse(String accountId, Instant expiresAt) {}
