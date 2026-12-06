package com.yris.cowatch.room.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * 강퇴 요청.
 *
 * @param userId 강퇴할 참여자
 */
public record KickRequest(@NotNull UUID userId) {}
