package com.yris.core.guiderequest.dto.interdomain.command;

import java.util.UUID;

/**
 * 회원 요청을 보낸 브라우저의 비회원 요청을 회원 요청으로 옮긴다.
 *
 * @param userId 요청한 계정
 * @param visitorId 그 브라우저가 쓰던 방문자 번호
 */
public record MergeGuideRequestsCommand(long userId, UUID visitorId) {}
