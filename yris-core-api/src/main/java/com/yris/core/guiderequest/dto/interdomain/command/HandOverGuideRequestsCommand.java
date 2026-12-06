package com.yris.core.guiderequest.dto.interdomain.command;

import java.util.UUID;

/**
 * 한 브라우저의 예전 방문자 번호 요청을 지금 번호로 넘긴다.
 *
 * @param fromVisitorId FE 저장소가 들고 있던 예전 번호(요청 헤더)
 * @param toVisitorId 쿠키의 지금 번호
 */
public record HandOverGuideRequestsCommand(UUID fromVisitorId, UUID toVisitorId) {}
