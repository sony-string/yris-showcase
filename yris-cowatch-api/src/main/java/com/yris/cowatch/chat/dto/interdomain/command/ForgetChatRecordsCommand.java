package com.yris.cowatch.chat.dto.interdomain.command;

import java.util.List;
import java.util.UUID;

/**
 * 사용자들의 채팅 기록을 정리한다 — 신고는 행을 두고 번호만 익명 번호로 끊고, 클린챗 설정은 지운다. 보관 기간이 지난 비회원 정리가 부른다. 채팅 메시지는 다른 저장소라
 * 여기서 다루지 않는다.
 *
 * @param userIds 지울 사용자 번호 — 부르는 쪽이 회원이 아님을 보장한다
 */
public record ForgetChatRecordsCommand(List<UUID> userIds) {}
