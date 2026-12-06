package com.yris.cowatch.chat.dto.interdomain.command;

import java.util.UUID;

/**
 * 클린챗 설정 저장.
 *
 * @param userId 설정 주인
 * @param enabled 클린챗 켜짐
 */
public record UpdateCleanbotSettingCommand(UUID userId, boolean enabled) {}
