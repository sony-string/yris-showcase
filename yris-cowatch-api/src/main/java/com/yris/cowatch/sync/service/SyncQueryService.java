package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.sync.dto.interdomain.query.SyncStateQuery;
import com.yris.cowatch.sync.dto.interdomain.result.SyncStateResult;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import com.yris.cowatch.sync.service.SyncInitializer.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * 동기화 상태 조회 REST — 참여자만, 응답 순간 기준(SPEC §2 「조회 REST」). 상태가 없는 열린 방이면 만들어서 돌려준다(LD-1).
 *
 * <p>참여 판정은 방 도메인 인터페이스이고, 읽기는 동기화 상태만 본다(SD-20). 상태가 없으면 방 찾기로 열린 방인지 정한 뒤 만든다. 참여 판정의 거절은 방 도메인
 * 슬러그 그대로다. Redis·DB 실패는 503 {@code sync-unavailable}이다. 본문의 {@code cause}는 마지막 바뀜 원인이다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Service
public class SyncQueryService {

  static final String TRIGGER = "rest";

  private final RoomAccess rooms;
  private final SyncRedisRepository repository;
  private final SyncScriptRunner scripts;
  private final SyncInitializer initializer;
  private final SyncProperties properties;

  SyncQueryService(
      RoomAccess rooms,
      SyncRedisRepository repository,
      SyncScriptRunner scripts,
      SyncInitializer initializer,
      SyncProperties properties) {
    this.rooms = rooms;
    this.repository = repository;
    this.scripts = scripts;
    this.initializer = initializer;
    this.properties = properties;
  }

  /**
   * @throws RoomAccessException 참여 판정의 거절, 상태를 만들려다 끝난 방·없는 방으로 판명
   * @throws SyncException {@code sync-unavailable}
   */
  public SyncStateResult get(SyncStateQuery query) {
    String roomId = query.roomId();
    try {
      rooms.requireMember(roomId, query.userId());
      return read(roomId);
    } catch (DataAccessException | TransactionException e) {
      log.atWarn()
          .setMessage("sync.unavailable")
          .addKeyValue("roomId", roomId)
          .addKeyValue("op", TRIGGER)
          .addKeyValue("error", e.getClass().getName())
          .log();
      throw new SyncException(SyncErrorCode.UNAVAILABLE);
    }
  }

  private SyncStateResult read(String roomId) {
    for (int attempt = 0; attempt < 2; attempt++) {
      SyncReadResult read = repository.read(roomId);
      if (read.code() == SyncScriptCode.OK) {
        StoredSyncState state = scripts.parse(read.state());
        return SyncWireState.of(
                state, read.nowMs(), state.lastCause(), properties.hostGrace().toMillis())
            .toResult();
      }
      Result result = initializer.initFound(roomId, TRIGGER);
      if (result == Result.ROOM_ENDED) {
        scripts.cleanup(roomId);
        throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
      }
      if (result == Result.ROOM_NOT_FOUND) {
        scripts.cleanup(roomId);
        throw new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND);
      }
    }
    log.atWarn()
        .setMessage("sync.unavailable")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", TRIGGER)
        .addKeyValue("error", "retry-exhausted")
        .log();
    throw new SyncException(SyncErrorCode.UNAVAILABLE);
  }
}
