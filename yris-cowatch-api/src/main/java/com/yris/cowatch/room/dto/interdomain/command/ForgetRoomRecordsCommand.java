package com.yris.cowatch.room.dto.interdomain.command;

import java.util.List;
import java.util.UUID;

/**
 * 사용자들의 방 기록(참여 행)을 지운다 — 보관 기간이 지난 비회원 정리가 부른다.
 *
 * @param userIds 지울 사용자 번호 — 부르는 쪽이 회원이 아님을 보장한다
 */
public record ForgetRoomRecordsCommand(List<UUID> userIds) {}
