package com.yris.cowatch.room.service;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 새 참여·강퇴를 기록으로 넘긴다 — 응답은 RDS 쓰기를 기다리지 않는다. */
@Component
public class RoomRecordListener {

  private final RoomRecordSubmitter submitter;

  public RoomRecordListener(RoomRecordSubmitter submitter) {
    this.submitter = submitter;
  }

  @EventListener
  void onJoined(RoomJoined joined) {
    submitter.submit(new JoinRecord(joined.roomId(), joined.userId(), joined.at()));
  }

  @EventListener
  void onKicked(MemberKicked kicked) {
    submitter.submit(
        new KickRecord(kicked.roomId(), kicked.userId(), kicked.kickedBy(), kicked.at()));
  }
}
