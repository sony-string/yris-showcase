package com.yris.cowatch.guest.service;

import com.yris.cowatch.block.dto.interdomain.result.ForgottenBlocksResult;
import com.yris.cowatch.chat.dto.interdomain.result.ForgottenChatRecordsResult;
import com.yris.cowatch.room.dto.interdomain.result.ForgottenRoomRecordsResult;

/**
 * 정리 한 회차에 한 일의 수 — 운영 기록 한 줄에 싣는다.
 *
 * @param accessesDeleted 지운 접속 기록 행
 * @param guestsDeleted 지운 비회원 행
 * @param participationsDeleted 지운 참여 행
 * @param reportsAnonymized 번호를 익명 번호로 바꾼 신고 행(신고한 사람·신고당한 사람 칸 — 칸마다 센다)
 * @param chatSettingsDeleted 지운 클린챗 설정 행
 * @param blocksDeleted 지운 차단 행
 */
public record GuestPurgeResult(
    int accessesDeleted,
    int guestsDeleted,
    int participationsDeleted,
    int reportsAnonymized,
    int chatSettingsDeleted,
    int blocksDeleted) {

  static GuestPurgeResult accessesOnly(int accessesDeleted) {
    return new GuestPurgeResult(accessesDeleted, 0, 0, 0, 0, 0);
  }

  GuestPurgeResult plus(
      int guests,
      ForgottenRoomRecordsResult rooms,
      ForgottenChatRecordsResult chats,
      ForgottenBlocksResult blocks) {
    return new GuestPurgeResult(
        accessesDeleted,
        guestsDeleted + guests,
        participationsDeleted + rooms.participationsDeleted(),
        reportsAnonymized + chats.reportersAnonymized() + chats.reportedAnonymized(),
        chatSettingsDeleted + chats.settingsDeleted(),
        blocksDeleted + blocks.deleted());
  }
}
