package com.yris.cowatch.room.service;

import com.yris.cowatch.room.dto.interdomain.command.ForgetRoomRecordsCommand;
import com.yris.cowatch.room.dto.interdomain.result.ForgottenRoomRecordsResult;
import com.yris.cowatch.room.repository.RoomUserRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자들의 방 기록 정리 — 참여 행을 지운다. 같은 번호로 다시 불러도 결과가 같다(이미 지운 행은 다시 걸리지 않는다). */
@Service
public class RoomUserRecordService {

  private final RoomUserRecordRepository records;

  public RoomUserRecordService(RoomUserRecordRepository records) {
    this.records = records;
  }

  @Transactional
  public ForgottenRoomRecordsResult forget(ForgetRoomRecordsCommand command) {
    if (command.userIds().isEmpty()) {
      return new ForgottenRoomRecordsResult(0);
    }
    return new ForgottenRoomRecordsResult(records.deleteParticipations(command.userIds()));
  }
}
