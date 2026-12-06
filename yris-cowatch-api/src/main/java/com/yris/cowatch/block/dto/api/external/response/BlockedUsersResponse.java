package com.yris.cowatch.block.dto.api.external.response;

import java.util.List;
import java.util.UUID;

/**
 * 내 차단 목록 {@code GET /v1/blocked-users}의 본문. 배열을 객체로 감싸 두어 필드를 더해도 기존 클라이언트가 깨지지 않는다.
 *
 * @param userIds 차단한 UID 전부 — 순서 무보장, 없으면 빈 배열. 차단 시각은 내보내지 않는다
 */
public record BlockedUsersResponse(List<UUID> userIds) {}
