package com.yris.cowatch.room.service;

import com.yris.cowatch.common.record.RoomRecordWriter;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 강퇴 기록 작성기 — {@code (room_id, user_uid)} 기준 upsert 한 문장이다. 행이 없으면 입장 시각을 강퇴 시각으로 넣고, 있으면 비어 있는 강퇴
 * 칸만 채운다.
 *
 * <p>충돌하면 늘 한 행이 갱신되므로 쓴 행이 없다는 것은 방 행이 없다는 뜻이다 — ERROR를 남기고 버린다. 다시 시도해도 생기지 않는다.
 */
@Slf4j
@Component
public class KickRecordWriter implements RoomRecordWriter<KickRecord> {

  static final String TYPE = "KICK";

  private final RoomRowRepository rows;

  public KickRecordWriter(RoomRowRepository rows) {
    this.rows = rows;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<KickRecord> recordType() {
    return KickRecord.class;
  }

  @Override
  public void write(KickRecord record) {
    Optional<UUID> roomUid = RoomIds.parse(record.roomId());
    int written =
        roomUid
            .map(
                uid -> rows.kickParticipation(uid, record.userId(), record.kickedBy(), record.at()))
            .orElse(0);
    if (written == 0) {
      log.error("kick record dropped — room row missing roomId={}", record.roomId());
    }
  }
}
