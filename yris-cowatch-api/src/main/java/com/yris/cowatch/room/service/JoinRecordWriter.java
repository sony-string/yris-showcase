package com.yris.cowatch.room.service;

import com.yris.cowatch.common.record.RoomRecordWriter;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 참여 기록 작성기 — {@code (room_id, user_uid)} 기준 upsert 한 문장이다. 없으면 넣고, 있으면 입장 시각을 둘 중 이른 값으로 남긴다.
 *
 * <p>방 행이 없으면 ERROR를 남기고 버린다 — 다시 시도해도 생기지 않는다.
 */
@Slf4j
@Component
public class JoinRecordWriter implements RoomRecordWriter<JoinRecord> {

  static final String TYPE = "JOIN";

  private final RoomRowRepository rows;

  public JoinRecordWriter(RoomRowRepository rows) {
    this.rows = rows;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<JoinRecord> recordType() {
    return JoinRecord.class;
  }

  @Override
  public void write(JoinRecord record) {
    Optional<UUID> roomUid = RoomIds.parse(record.roomId());
    int written =
        roomUid.map(uid -> rows.upsertParticipation(uid, record.userId(), record.at())).orElse(0);
    if (written == 0) {
      log.error("join record dropped — room row missing roomId={}", record.roomId());
    }
  }
}
