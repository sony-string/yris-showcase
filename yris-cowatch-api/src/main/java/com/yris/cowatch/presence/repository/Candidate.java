package com.yris.cowatch.presence.repository;

import java.util.UUID;

/**
 * 위임 후보 한 명.
 *
 * @param userId 후보
 * @param joinScore 입장 순서 점수(작을수록 먼저 들어왔다)
 */
public record Candidate(UUID userId, long joinScore) {}
