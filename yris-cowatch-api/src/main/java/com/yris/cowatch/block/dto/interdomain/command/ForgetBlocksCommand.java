package com.yris.cowatch.block.dto.interdomain.command;

import java.util.List;
import java.util.UUID;

/**
 * 사용자들이 낀 차단 행을 지운다 — 보관 기간이 지난 비회원 정리가 부른다(회원이 비회원 번호를 차단한 행).
 *
 * @param userIds 지울 사용자 번호 — 부르는 쪽이 회원이 아님을 보장한다
 */
public record ForgetBlocksCommand(List<UUID> userIds) {}
