package com.yris.cowatch.block.dto.interdomain.query;

import java.util.UUID;

/**
 * 차단 목록 조회.
 *
 * @param blockerId 목록 주인(로그인 사용자)
 */
public record BlockedUsersQuery(UUID blockerId) {}
