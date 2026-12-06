package com.yris.cowatch.chat.dto.interdomain.query;

import java.util.UUID;

/**
 * 클린챗 설정 조회.
 *
 * @param userId 설정 주인
 */
public record CleanbotSettingQuery(UUID userId) {}
