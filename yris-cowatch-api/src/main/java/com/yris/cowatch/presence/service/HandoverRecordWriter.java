package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.record.RoomRecordWriter;
import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.presence.repository.HostHandoverRepository;
import com.yris.cowatch.room.service.RoomIds;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 방장 위임 기록 작성기 — {@code (room_id, host_version)} 기준 upsert 한 문장이다. 같은 버전이 두 번 와도 첫 행이 남는다.
 *
 * <p>충돌하면 늘 한 행을 건드리므로 쓴 행이 없다는 것은 방 행이 없다는 뜻이다 — ERROR를 남기고 버린다. 다시 시도해도 생기지 않는다. 대체 프로파일에서도 같은
 * 빈이다.
 */
@Slf4j
@Component
public class HandoverRecordWriter implements RoomRecordWriter<HandoverRecord> {

  static final String TYPE = "HANDOVER";

  private final HostHandoverRepository handovers;

  public HandoverRecordWriter(HostHandoverRepository handovers) {
    this.handovers = handovers;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<HandoverRecord> recordType() {
    return HandoverRecord.class;
  }

  @Override
  public void write(HandoverRecord record) {
    Optional<UUID> roomUid = RoomIds.parse(record.roomId());
    int written =
        roomUid
            .map(
                uid ->
                    handovers.insert(
                        uid,
                        record.previousHostId(),
                        record.newHostId(),
                        record.hostVersion(),
                        record.reason(),
                        record.at()))
            .orElse(0);
    if (written == 0) {
      log.error("handover record dropped — room row missing roomId={}", record.roomId());
    }
  }
}
