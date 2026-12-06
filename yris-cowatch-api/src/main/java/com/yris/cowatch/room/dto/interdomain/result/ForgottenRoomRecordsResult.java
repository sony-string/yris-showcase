package com.yris.cowatch.room.dto.interdomain.result;

/**
 * 방 기록 지우기 결과 — 정리 작업의 운영 기록에 싣는 수다.
 *
 * @param participationsDeleted 지운 참여 행
 */
public record ForgottenRoomRecordsResult(int participationsDeleted) {}
